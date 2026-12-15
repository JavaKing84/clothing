package com.yilian.clothing.application.service;

import com.yilian.clothing.common.BizException;
import com.yilian.clothing.common.PageResult;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.domain.model.Operator;
import com.yilian.clothing.domain.model.Spu;
import com.yilian.clothing.domain.model.TryOnTask;
import com.yilian.clothing.domain.model.TryOnTaskBrief;
import com.yilian.clothing.domain.repository.CatalogRepository;
import com.yilian.clothing.domain.repository.TryOnRepository;
import com.yilian.clothing.infrastructure.ai.AiImageClient;
import com.yilian.clothing.infrastructure.ai.AiTryOnProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Optional;

/**
 * AI 试衣应用服务。
 *
 * <p>流程：校验输入 → 落库 QUEUED → 调图像模型 → SUCCEEDED/FAILED。
 * 同步生成（一次 HTTP 请求内完成）：门店场景一次试衣 10~60 秒，
 * 前端转圈等待即可，不值得为它引一套异步任务框架。</p>
 *
 * <p>额度：每人每日成功生成上限由 app.ai-tryon.daily-quota 控制，
 * 只数 SUCCEEDED——失败的尝试不扣额度，但全部留痕。</p>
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
    private final AiImageClient aiImageClient;
    private final AiTryOnProperties props;
    private final BizNoGenerator bizNoGenerator;

    public TryOnAppService(TryOnRepository tryOnRepository, CatalogRepository catalogRepository,
                           AiImageClient aiImageClient, AiTryOnProperties props, BizNoGenerator bizNoGenerator) {
        this.tryOnRepository = tryOnRepository;
        this.catalogRepository = catalogRepository;
        this.aiImageClient = aiImageClient;
        this.props = props;
        this.bizNoGenerator = bizNoGenerator;
    }

    public record CreateCmd(String spuNo, String garmentImage, String modelImage, String prompt) {
    }

    public record TryOnView(long id, String taskNo, String status, String resultImage,
                            String errorMsg, String provider, Long elapsedMs) {
    }

    public TryOnView create(Operator operator, CreateCmd cmd) {
        if (!props.configured()) {
            throw BizException.of(ResultCode.SYSTEM_ERROR, "AI 试衣未配置：请在 .env 填写 AI_TRYON_BASE_URL 与 AI_TRYON_API_KEY");
        }
        String garment = validateImage(cmd.garmentImage(), "服装图");
        String model = validateImage(cmd.modelImage(), "模特图");

        // 店内款：校验货号存在并冗余货号/品名，方便列表页直接认款
        Long spuId = null;
        String spuNo = null;
        String spuName = null;
        if (cmd.spuNo() != null && !cmd.spuNo().isBlank()) {
            spuNo = cmd.spuNo().strip();
            Optional<Spu> spu = catalogRepository.findSpuByNo(spuNo, false);
            if (spu.isEmpty()) {
                throw BizException.of(ResultCode.SPU_NOT_FOUND, "货号不存在：" + spuNo);
            }
            spuId = spu.get().id();
            spuName = spu.get().spuName();
        }

        long used = tryOnRepository.countTodaySucceededByOperator(operator.id());
        if (used >= props.dailyQuota()) {
            throw BizException.of(ResultCode.RATE_LIMITED,
                    "今日试衣额度已用完（" + props.dailyQuota() + " 次/天），明天再来");
        }

        long taskId = tryOnRepository.insert(new TryOnTask(
                0, bizNoGenerator.tryOnNo(), operator.shopId(), operator.id(), operator.nickname(),
                spuId, spuNo, spuName,
                spuNo == null ? "UPLOAD" : "CATALOG", "UPLOAD",
                garment, model,
                cmd.prompt() == null || cmd.prompt().isBlank() ? null : cmd.prompt().strip(),
                TryOnTask.QUEUED, null, null, null, null, null, null));

        tryOnRepository.markRunning(taskId);
        long start = System.currentTimeMillis();
        try {
            String prompt = cmd.prompt() == null || cmd.prompt().isBlank()
                    ? PROMPT_TEMPLATE : cmd.prompt().strip() + "\n" + PROMPT_TEMPLATE;
            AiImageClient.GenerateResult result = aiImageClient.generate(garment, model, prompt);
            long elapsed = System.currentTimeMillis() - start;
            tryOnRepository.markSucceeded(taskId, result.dataUrl(), result.provider(), elapsed);
            log.info("试衣成功 task={} operator={} elapsed={}ms", taskId, operator.id(), elapsed);
            return new TryOnView(taskId, "", TryOnTask.SUCCEEDED, result.dataUrl(), null, result.provider(), elapsed);
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (msg.length() > 250) {
                msg = msg.substring(0, 250);
            }
            tryOnRepository.markFailed(taskId, msg);
            log.warn("试衣失败 task={} operator={} err={}", taskId, operator.id(), msg);
            throw BizException.of(ResultCode.SYSTEM_ERROR, "试衣生成失败：" + msg);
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

    /** 配置状态：前端据此决定按钮是否可用、提示文案。不泄漏 key 本身。 */
    public java.util.Map<String, Object> status() {
        return java.util.Map.of(
                "configured", props.configured(),
                "model", props.model(),
                "dailyQuota", props.dailyQuota());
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