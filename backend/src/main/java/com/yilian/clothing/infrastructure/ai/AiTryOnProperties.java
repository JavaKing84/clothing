package com.yilian.clothing.infrastructure.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 试衣配置（application.yml 的 app.ai-tryon 段）。
 *
 * <p>默认关闭：没配 API key 时接口直接报"未配置"，不会拿空 key 去打外部服务。</p>
 *
 * @param baseUrl      OpenAI 兼容图像端点根地址，如 https://api.openai.com/v1
 * @param apiKey       Bearer token
 * @param model        模型名，如 gpt-image-1 / gemini-2.0-flash-exp-image-generation
 * @param size         输出尺寸，如 1024x1536（竖版试衣照）
 * @param timeoutMs    读超时；图像生成慢，默认 120 秒
 * @param maxImageBytes 单张上传图上限（base64 解码后），默认 6MB
 * @param dailyQuota   每人每日成功生成上限，防额度被刷爆
 */
@ConfigurationProperties(prefix = "app.ai-tryon")
public record AiTryOnProperties(
        String baseUrl,
        String apiKey,
        String model,
        String size,
        long timeoutMs,
        int maxImageBytes,
        int dailyQuota
) {

    public AiTryOnProperties {
        if (baseUrl == null) baseUrl = "";
        if (apiKey == null) apiKey = "";
        if (model == null) model = "gpt-image-1";
        if (size == null) size = "1024x1536";
        if (timeoutMs <= 0) timeoutMs = 120_000;
        if (maxImageBytes <= 0) maxImageBytes = 6 * 1024 * 1024;
        if (dailyQuota <= 0) dailyQuota = 20;
    }

    public boolean configured() {
        return !baseUrl.isBlank() && !apiKey.isBlank();
    }
}