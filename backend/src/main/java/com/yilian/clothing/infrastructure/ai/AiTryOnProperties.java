package com.yilian.clothing.infrastructure.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 试衣配置（application.yml 的 app.ai-tryon 段）。
 *
 * <p>支持三种模式：
 * <ul>
 *   <li>{@code REAL}：已配置 OpenAI 兼容图像端点（baseUrl + apiKey）；</li>
 *   <li>{@code DEMO}：未配置外部 Key 但开启了 {@code demoFallback=true}，本地合成双图预览卡跑通 MQ 异步流程；</li>
 *   <li>{@code DISABLED}：均未开启时提示未配置。</li>
 * </ul></p>
 */
@ConfigurationProperties(prefix = "app.ai-tryon")
public record AiTryOnProperties(
        String baseUrl,
        String apiKey,
        String model,
        String size,
        long timeoutMs,
        int maxImageBytes,
        int dailyQuota,
        boolean demoFallback
) {

    public AiTryOnProperties {
        if (baseUrl == null) baseUrl = "";
        if (apiKey == null) apiKey = "";
        if (model == null || model.isBlank()) model = "gpt-image-1";
        if (size == null || size.isBlank()) size = "1024x1536";
        if (timeoutMs <= 0) timeoutMs = 120_000;
        if (maxImageBytes <= 0) maxImageBytes = 6 * 1024 * 1024;
        if (dailyQuota <= 0) dailyQuota = 20;
    }

    public boolean configured() {
        return !baseUrl.isBlank() && !apiKey.isBlank();
    }

    public String mode() {
        if (configured()) {
            return "REAL";
        }
        return demoFallback ? "DEMO" : "DISABLED";
    }
}