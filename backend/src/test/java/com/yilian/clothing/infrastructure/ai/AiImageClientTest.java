package com.yilian.clothing.infrastructure.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class AiImageClientTest {

    @Test
    void generateDemoPreviewProducesValidJpegDataUrl() throws Exception {
        AiTryOnProperties props = new AiTryOnProperties("", "", "gpt-image-1", "1024x1536", 120000, 6_291_456, 20, true);
        AiImageClient client = new AiImageClient(new ObjectMapper(), props);

        String garment = sampleDataUrl(120, 160, Color.RED);
        String model = sampleDataUrl(200, 300, Color.BLUE);

        AiImageClient.GenerateResult res = client.generateDemoPreview(garment, model, "W26-1001 法式碎花连衣裙", "店内暖光");
        assertThat(res.provider()).isEqualTo("demo-composite");
        assertThat(res.dataUrl()).startsWith("data:image/jpeg;base64,");

        byte[] decoded = Base64.getDecoder().decode(AiImageClient.stripDataUrl(res.dataUrl()));
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(decoded));
        assertThat(out).isNotNull();
        assertThat(out.getWidth()).isEqualTo(900);
        assertThat(out.getHeight()).isEqualTo(1200);
    }

    @Test
    void stripDataUrlHandlesPrefixAndPlainBase64() {
        assertThat(AiImageClient.stripDataUrl("data:image/png;base64,abc123")).isEqualTo("abc123");
        assertThat(AiImageClient.stripDataUrl("plainbase64")).isEqualTo("plainbase64");
    }

    private static String sampleDataUrl(int w, int h, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }
}
