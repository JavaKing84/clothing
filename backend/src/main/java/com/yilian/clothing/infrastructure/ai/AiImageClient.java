package com.yilian.clothing.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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

    /**
     * 本地演示搭配合成预览：将模特照与服装图在无头环境下合成为 900x1200 的搭配图卡，
     * 用于零外部付费 Key 时验证并体验 RabbitMQ 异步队列全链路。
     */
    public GenerateResult generateDemoPreview(String garmentImageDataUrl, String modelImageDataUrl,
                                              String spuLabel, String prompt) {
        try {
            BufferedImage garment = decodeImage(garmentImageDataUrl);
            BufferedImage model = decodeImage(modelImageDataUrl);

            int width = 900;
            int height = 1200;
            BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = canvas.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

                // 暖米色背景渐变，与门店系统视觉一致
                g.setPaint(new GradientPaint(0, 0, new Color(251, 247, 239), 0, height, new Color(242, 233, 219)));
                g.fillRect(0, 0, width, height);

                // 顶部标签栏
                g.setColor(new Color(192, 57, 43));
                g.fill(new RoundRectangle2D.Double(36, 32, 220, 42, 20, 20));
                g.setColor(Color.WHITE);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
                g.drawString("AI TRY-ON PREVIEW", 54, 59);

                g.setColor(new Color(61, 56, 49));
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
                String title = (spuLabel == null || spuLabel.isBlank()) ? "Style Lookbook" : spuLabel;
                if (title.length() > 36) title = title.substring(0, 36) + "...";
                g.drawString(title, 280, 61);

                // 主体卡片：左侧模特，右侧服装叠加搭配角标
                drawImageCard(g, model, 36, 98, 520, 920);
                drawImageCard(g, garment, 580, 98, 284, 520);

                // 右下角搭配信息面板
                g.setColor(new Color(255, 253, 248));
                g.fill(new RoundRectangle2D.Double(580, 642, 284, 376, 20, 20));
                g.setColor(new Color(227, 218, 200));
                g.draw(new RoundRectangle2D.Double(580, 642, 284, 376, 20, 20));

                g.setColor(new Color(28, 26, 23));
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
                g.drawString("LOOKBOOK CARD", 604, 686);
                g.setColor(new Color(125, 116, 106));
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
                g.drawString("Mode: DEMO-COMPOSITE", 604, 724);
                g.drawString("Queue: RabbitMQ Async", 604, 752);
                String note = (prompt == null || prompt.isBlank()) ? "Standard boutique look" : prompt.strip();
                if (note.length() > 26) note = note.substring(0, 26) + "...";
                g.drawString("Note: " + note, 604, 788);

                // 底部提示栏
                g.setColor(new Color(28, 26, 23));
                g.fill(new RoundRectangle2D.Double(36, 1044, width - 72, 116, 20, 20));
                g.setColor(new Color(251, 247, 239));
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
                g.drawString("YILIAN BOUTIQUE  |  DEMO PREVIEW MODE", 62, 1094);
                g.setColor(new Color(210, 200, 186));
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
                g.drawString("Configure AI_TRYON_BASE_URL & AI_TRYON_API_KEY in .env to enable photorealistic AI rendering.", 62, 1128);
            } finally {
                g.dispose();
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(canvas, "jpg", out);
            return new GenerateResult(
                    "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray()),
                    "demo-composite");
        } catch (Exception e) {
            throw new AiImageException("演示试衣图合成失败：" + rootMessage(e));
        }
    }

    private static BufferedImage decodeImage(String dataUrl) throws Exception {
        byte[] bytes = Base64.getDecoder().decode(stripDataUrl(dataUrl));
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
        if (img == null) {
            throw new AiImageException("图片格式无法解析");
        }
        return img;
    }

    private static void drawImageCard(Graphics2D g, BufferedImage src, int x, int y, int w, int h) {
        g.setColor(Color.WHITE);
        g.fill(new RoundRectangle2D.Double(x, y, w, h, 20, 20));
        int pad = 10;
        int innerW = w - pad * 2;
        int innerH = h - pad * 2;
        double scale = Math.min((double) innerW / src.getWidth(), (double) innerH / src.getHeight());
        int dw = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int dh = Math.max(1, (int) Math.round(src.getHeight() * scale));
        int dx = x + pad + (innerW - dw) / 2;
        int dy = y + pad + (innerH - dh) / 2;
        g.drawImage(src, dx, dy, dw, dh, null);
        g.setColor(new Color(227, 218, 200));
        g.draw(new RoundRectangle2D.Double(x, y, w, h, 20, 20));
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