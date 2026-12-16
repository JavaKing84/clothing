package com.yilian.clothing.interfaces.controller;

import com.yilian.clothing.application.service.TryOnAppService;
import com.yilian.clothing.common.PageResult;
import com.yilian.clothing.domain.model.Operator;
import com.yilian.clothing.domain.model.Permission;
import com.yilian.clothing.domain.model.TryOnTaskBrief;
import com.yilian.clothing.infrastructure.security.AuthContext;
import com.yilian.clothing.infrastructure.security.RequirePermission;
import com.yilian.clothing.interfaces.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * AI 试衣（虚拟试穿）。
 *
 * <p>图片走 JSON body 里的 data URL 而不是 multipart：图像生成是长请求，
 * multipart 在反向代理与虚拟线程下都要额外调超时，data URL 让整条链路
 * 就是一次普通 POST，nginx 只需给 /api 放大 body 限制。</p>
 */
@Tag(name = "07 AI 试衣", description = "虚拟试穿：服装图 + 模特图 → 试衣效果图")
@RestController
@RequestMapping("/api/v1/tryon")
@RequirePermission(Permission.TRY_ON_USE)
public class TryOnController {

    private final TryOnAppService tryOnAppService;

    public TryOnController(TryOnAppService tryOnAppService) {
        this.tryOnAppService = tryOnAppService;
    }

    @Operation(summary = "配置状态（是否已接图像模型、每日额度）")
    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        return Result.ok(tryOnAppService.status());
    }

    @Operation(summary = "发起试衣（异步入队）", description = "spuNo 与 garmentImage 至少提供一个；立即返回 QUEUED 任务号")
    @PostMapping("/tasks")
    public Result<TryOnAppService.TryOnView> create(@Valid @RequestBody CreateRequest request) {
        Operator operator = AuthContext.current();
        return Result.ok(tryOnAppService.create(operator, new TryOnAppService.CreateCmd(
                request.spuNo(), request.garmentImage(), request.modelImage(),
                request.modelSource(), request.prompt(), request.saveCover())));
    }

    @Operation(summary = "任务详情（含结果图）")
    @GetMapping("/tasks/{id}")
    public Result<TryOnAppService.TryOnView> detail(@PathVariable long id) {
        return Result.ok(tryOnAppService.detail(AuthContext.current(), id));
    }

    @Operation(summary = "本店试衣记录（分页，不含图片大字段）")
    @GetMapping("/tasks")
    public Result<PageResult<TryOnTaskBrief>> list(@RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return Result.ok(tryOnAppService.list(AuthContext.current(), page, size));
    }

    public record CreateRequest(
            @Size(max = 32) String spuNo,
            String garmentImage,
            @NotBlank String modelImage,
            @Size(max = 16) String modelSource,
            @Size(max = 500) String prompt,
            Boolean saveCover) {
    }
}