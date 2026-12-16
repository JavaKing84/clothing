package com.yilian.clothing.application.service;

import com.yilian.clothing.common.BizException;
import com.yilian.clothing.common.PageResult;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.domain.model.Operator;
import com.yilian.clothing.domain.model.Spu;
import com.yilian.clothing.domain.model.TryOnTask;
import com.yilian.clothing.domain.model.TryOnTaskBrief;
import com.yilian.clothing.domain.repository.CatalogRepository;
import com.yilian.clothing.domain.repository.SupportRepository;
import com.yilian.clothing.domain.repository.TryOnRepository;
import com.yilian.clothing.infrastructure.ai.AiImageClient;
import com.yilian.clothing.infrastructure.ai.AiTryOnProperties;
import com.yilian.clothing.infrastructure.mq.RabbitConfig;
import com.yilian.clothing.infrastructure.security.AuthContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * AI 试衣应用服务（RabbitMQ 异步队列版）。
 *
 * <p>流程：校验输入与额度 → 落库 QUEUED + 写入事务发件箱 {@code msg_outbox} →
 * {@code OutboxDispatcher} 投递到 RabbitMQ {@code q.tryon.generate} →
 * {@code TryOnWorkerListener} 并发消费生成效果图 → 前端轮询任务状态。</p>
 *
 * <p>同时支持直接选店内款（自动读取 {@code cat_spu.cover_image}）以及未配置外部 Key 时
 * 的本地搭配图卡演示模式（{@code mode=DEMO}）。</p>
 */
@Service
public class TryOnAppService {

    private static final Logger log = LoggerFactory.getLogger(TryOnAppService.class);

    private static final String PROMPT_TEMPLATE = """
            虚拟试衣：把第一张图中的服装自然地穿到第二张图中的人物身上。
            保持人物的脸型、发型、体型、姿势与背景不变；服装的图案、颜色、版型与第一张图一致；
            光影与褶皱符合人物姿态，输出写实照片级效果，竖构图。
            """;

    private final TryOnRepository tryOnRepository;
    private final CatalogRepository catalogRepository;
    private final SupportRepository supportRepository;
    private final AiImageClient aiImageClient;
    private final AiTryOnProperties props;
    private final BizNoGenerator bizNoGenerator;

    public TryOnAppService(TryOnRepository tryOnRepository, CatalogRepository catalogRepository,
                           SupportRepository supportRepository, AiImageClient aiImageClient,
                           AiTryOnProperties props, BizNoGenerator bizNoGenerator) {
        this.tryOnRepository = tryOnRepository;
        this.catalogRepository = catalogRepository;
        this.supportRepository = supportRepository;
        this.aiImageClient = aiImageClient;
        this.props = props;
        this.bizNoGenerator = bizNoGenerator;
    }

    public record CreateCmd(String spuNo, String garmentImage, String modelImage,
                            String modelSource, String prompt, Boolean saveCover) {
    }

    public record TryOnView(long id, String taskNo, String status, String resultImage,
                            String errorMsg, String provider, Long elapsedMs) {
    }

    @Transactional
    public TryOnView create(Operator operator, CreateCmd cmd) {
        String mode = props.mode();
        if ("DISABLED".equals(mode)) {
            throw BizException.of(ResultCode.SYSTEM_ERROR,
                    "AI 试衣未配置：请在 .env 填写 AI_TRYON_BASE_URL 与 AI_TRYON_API_KEY（或开启 AI_TRYON_DEMO_FALLBACK=true）");
        }
        String model = validateImage(cmd.modelImage(), "模特图");

        Long spuId = null;
        String spuNo = null;
        String spuName = null;
        String garmentRaw = cmd.garmentImage();
        if (cmd.spuNo() != null && !cmd.spuNo().isBlank()) {
            spuNo = cmd.spuNo().strip();
            Optional<Spu> spu = catalogRepository.findSpuByNo(spuNo, false);
            if (spu.isEmpty()) {
                throw BizException.of(ResultCode.SPU_NOT_FOUND, "货号不存在：" + spuNo);
            }
            spuId = spu.get().id();
            spuName = spu.get().spuName();
            if (garmentRaw == null || garmentRaw.isBlank()) {
                garmentRaw = catalogRepository.findSpuCoverImage(spuId).orElse("");
                if (garmentRaw.isBlank()) {
                    throw BizException.of(ResultCode.PARAM_ERROR,
                            "该款暂未设置实拍主图，请先上传服装图（可勾选保存为款式主图）");
                }
            }
        }
        String garment = validateImage(garmentRaw, "服装图");
        if (spuId != null && Boolean.TRUE.equals(cmd.saveCover())) {
            catalogRepository.updateSpuCoverImage(spuId, garment);
        }

        tryOnRepository.lockOperatorQuota(operator.id());
        long used = tryOnRepository.countTodayOccupiedByOperator(operator.id());
        if (used >= props.dailyQuota()) {
            throw BizException.of(ResultCode.RATE_LIMITED,
                    "今日试衣额度已用完（" + props.dailyQuota() + " 次/天），明天再来");
        }

        String taskNo = bizNoGenerator.tryOnNo();
        String modelSource = "BUILTIN".equalsIgnoreCase(cmd.modelSource()) ? "BUILTIN" : "UPLOAD";
        long taskId = tryOnRepository.insert(new TryOnTask(
                0, taskNo, operator.shopId(), operator.id(), operator.nickname(),
                spuId, spuNo, spuName,
                spuNo == null ? "UPLOAD" : "CATALOG", modelSource,
                garment, model,
                cmd.prompt() == null || cmd.prompt().isBlank() ? null : cmd.prompt().strip(),
                TryOnTask.QUEUED, null, null, null, null, null, null));

        supportRepository.appendOutbox(
                taskNo,
                "TRYON_CREATE",
                RabbitConfig.EXCHANGE,
                RabbitConfig.RK_TRYON_CREATE,
                "{\"taskId\":" + taskId + ",\"taskNo\":\"" + taskNo + "\"}");

        log.info("试衣任务已入队 taskId={} taskNo={} mode={} operator={}", taskId, taskNo, mode, operator.id());
        return new TryOnView(taskId, taskNo, TryOnTask.QUEUED, null, null, mode, null);
    }

    /**
     * 消费者处理试衣任务：先原子抢占 QUEUED → RUNNING，再执行真实模型或本地演示合成。
     */
    public void processTask(long taskId) {
        if (!tryOnRepository.claimQueued(taskId)) {
            log.debug("试衣任务已被其他消费者处理或不在 QUEUED 状态 taskId={}", taskId);
            return;
        }
        Optional<TryOnTask> opt = tryOnRepository.findById(taskId);
        if (opt.isEmpty()) {
            return;
        }
        TryOnTask task = opt.get();
        long start = System.currentTimeMillis();
        try {
            AiImageClient.GenerateResult result;
            if (props.configured()) {
                String fullPrompt = (task.prompt() == null || task.prompt().isBlank())
                        ? PROMPT_TEMPLATE : task.prompt().strip() + "\n" + PROMPT_TEMPLATE;
                result = aiImageClient.generate(task.garmentImage(), task.modelImage(), fullPrompt);
            } else if (props.demoFallback()) {
                String spuLabel = task.spuNo() != null
                        ? task.spuNo() + (task.spuName() != null ? " " + task.spuName() : "")
                        : "Boutique Upload";
                result = aiImageClient.generateDemoPreview(task.garmentImage(), task.modelImage(), spuLabel, task.prompt());
            } else {
                throw new IllegalStateException("AI 试衣服务未配置");
            }
            long elapsed = System.currentTimeMillis() - start;
            tryOnRepository.markSucceeded(taskId, result.dataUrl(), result.provider(), elapsed);
            log.info("试衣任务完成 taskId={} taskNo={} provider={} elapsed={}ms",
                    taskId, task.taskNo(), result.provider(), elapsed);
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (msg.length() > 250) {
                msg = msg.substring(0, 250);
            }
            tryOnRepository.markFailed(taskId, msg);
            log.warn("试衣任务失败 taskId={} taskNo={} err={}", taskId, task.taskNo(), msg);
        }
    }

    /** 详情：带结果图。只允许本店的人看本店任务。 */
    public TryOnView detail(Operator operator, long id) {
        TryOnTask task = tryOnRepository.findById(id)
                .filter(t -> t.shopId() == operator.shopId())
                .orElseThrow(() -> BizException.of(ResultCode.NOT_FOUND, "任务不存在"));
        return new TryOnView(task.id(), task.taskNo(), task.status(), task.resultImage(),
                task.errorMsg(), task.provider(), task.elapsedMs());
    }

    public PageResult<TryOnTaskBrief> list(Operator operator, int page, int size) {
        return tryOnRepository.pageBrief(operator.shopId(), Math.max(page, 1), Math.min(Math.max(size, 1), 50));
    }

    /** 配置状态：前端据此决定按钮是否可用、提示文案及今日已用额度。 */
    public Map<String, Object> status() {
        Operator op = AuthContext.current();
        long usedToday = op == null ? 0L : tryOnRepository.countTodayOccupiedByOperator(op.id());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("configured", !"DISABLED".equals(props.mode()));
        map.put("realAiConfigured", props.configured());
        map.put("mode", props.mode());
        map.put("model", props.configured() ? props.model() : "demo-composite");
        map.put("dailyQuota", props.dailyQuota());
        map.put("usedToday", usedToday);
        return map;
    }

    private String validateImage(String dataUrl, String label) {
        if (dataUrl == null || dataUrl.isBlank()) {
            throw BizException.of(ResultCode.PARAM_ERROR, label + "不能为空");
        }
        String url = dataUrl.strip();
        if (!url.startsWith("data:image/")) {
            throw BizException.of(ResultCode.PARAM_ERROR, label + "必须是图片（data URL）");
        }
        int comma = url.indexOf(',');
        if (comma < 0) {
            throw BizException.of(ResultCode.PARAM_ERROR, label + "格式不正确");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(url.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            throw BizException.of(ResultCode.PARAM_ERROR, label + " base64 解码失败");
        }
        if (bytes.length == 0) {
            throw BizException.of(ResultCode.PARAM_ERROR, label + "内容为空");
        }
        if (bytes.length > props.maxImageBytes()) {
            throw BizException.of(ResultCode.PARAM_ERROR,
                    label + "过大（上限 " + (props.maxImageBytes() / 1024 / 1024) + "MB），请压缩后再传");
        }
        return url;
    }
}
