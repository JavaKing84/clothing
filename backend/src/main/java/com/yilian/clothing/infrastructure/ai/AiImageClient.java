package com.yilian.clothing.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * 图像生成客户端：OpenAI 兼容 {@code /images/generations} 接口。
 *
 * <p>为什么只对接一种协议：Gemini、通义万相、SiliconFlow、本地 SD-WebUI
 * 都有 OpenAI 兼容或近兼容的图像端点，baseUrl + model + key 三个配置就能切换，
 * 不需要为每家写一个适配器。</p>
 *
 * <p>请求体里 image 字段传 data URL（部分提供方要求纯 base64，由 {@link #stripDataUrl}
 * 处理）；响应兼容两种形态：{@code data[].b64_json} 与 {@code data[].url}。</p>
 */
@Component
public class AiImageClient {

    private final RestClient restClient;
    private final ObjectMapper json;
    private final AiTryOnProperties props;

    public AiImageClient(ObjectMapper json, AiTryOnProperties props) {
        this.json = json;
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        // 图像生成慢，读超时要给足；这里按配置走，默认 120s
        factory.setReadTimeout(Duration.ofMillis(props.timeoutMs()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * 生成试衣图。返回 data URL（{@code data:image/png;base64,...}）。
     *
     * @param garmentImageDataUrl 服装图 data URL
     * @param modelImageDataUrl   模特/顾客照 data URL
     * @param prompt              完整提示词
     */
    public GenerateResult generate(String garmentImageDataUrl, String modelImageDataUrl, String prompt) {
        String baseUrl = props.baseUrl().replaceAll("/+$", "");
        String url = baseUrl + "/images/generations";

        Map<String, Object> body = Map.of(
                "model", props.model(),
                "prompt", prompt,
                "n", 1,
                "size", props.size(),
                "response_format", "b64_json",
                "image", stripDataUrl(garmentImageDataUrl),
                "reference_image", stripDataUrl(modelImageDataUrl)
        );

        try {
            String resp = restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + props.apiKey())
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return parse(resp);
        } catch (Exception e) {
            throw new AiImageException("图像服务调用失败：" + rootMessage(e));
        }
    }

    private GenerateResult parse(String resp) {
        try {
            JsonNode root = json.readTree(resp);
            JsonNode data = root.path("data");
            if (data.isArray() && !data.isEmpty()) {
                JsonNode first = data.get(0);
                if (first.hasNonNull("b64_json")) {
                    String b64 = first.get("b64_json").asText();
                    return new GenerateResult("data:image/png;base64," + b64, props.model());
                }
                if (first.hasNonNull("url")) {
                    // 少数提供方只回 URL：转存成本地 data URL，避免前端拿外网短命链接
                    String remote = first.get("url").asText();
                    String fetched = fetchAsDataUrl(remote);
                    return new GenerateResult(fetched, props.model());
                }
            }
            // 兼容部分网关把错误塞在 200 响应里的情况
            if (root.hasNonNull("error")) {
                throw new AiImageException("图像服务返回错误：" + root.path("error").path("message").asText("未知"));
            }
            throw new AiImageException("图像服务响应缺少 data 字段");
        } catch (AiImageException e) {
            throw e;
        } catch (Exception e) {
            throw new AiImageException("图像服务响应解析失败：" + rootMessage(e));
        }
    }

    private String fetchAsDataUrl(String remoteUrl) {
        try {
            byte[] bytes = restClient.get().uri(remoteUrl).retrieve().body(byte[].class);
            if (bytes == null || bytes.length == 0) {
                throw new AiImageException("图像服务返回的 URL 下载为空");
            }
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);
        } catch (AiImageException e) {
            throw e;
        } catch (Exception e) {
            throw new AiImageException("下载生成图失败：" + rootMessage(e));
        }
    }

    /** 去掉 data URL 前缀，只留纯 base64；已是纯 base64 的原样返回。 */
    static String stripDataUrl(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        return dataUrl.startsWith("data:") && comma > 0 ? dataUrl.substring(comma + 1) : dataUrl;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage();
        return msg == null ? cur.getClass().getSimpleName() : msg;
    }

    public record GenerateResult(String dataUrl, String provider) {
    }

    public static class AiImageException extends RuntimeException {
        public AiImageException(String message) {
            super(message);
        }
    }
}