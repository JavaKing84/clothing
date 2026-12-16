package com.yilian.clothing.integration;

import com.yilian.clothing.application.service.TryOnAppService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FeatureFlowIT extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TryOnAppService tryOnAppService;

    @Test
    void tryOnAsyncOutboxDemoPreviewAndSpuCoverRoundTrip() throws Exception {
        String owner = login("13800000001");
        String img = samplePng(100, 140, Color.PINK);

        // 1. 上传并保存款式封面图
        Api putCover = call("PUT", "/api/v1/catalog/products/W26-1003/cover", Map.of("coverImage", img), owner);
        assertThat(putCover.ok()).as(putCover.body().toString()).isTrue();
        Api getCover = get("/api/v1/catalog/products/W26-1003/cover", owner);
        assertThat(getCover.ok()).isTrue();
        assertThat(getCover.data().path("coverImage").asText()).isEqualTo(img);

        // 2. 仅传 spuNo + modelImage 发起 AI 试衣：立即返回 QUEUED 并写 msg_outbox
        Api status = get("/api/v1/tryon/status", owner);
        assertThat(status.ok()).isTrue();
        assertThat(status.data().path("mode").asText()).isEqualTo("DEMO");

        Api created = post("/api/v1/tryon/tasks", Map.of(
                "spuNo", "W26-1003",
                "modelImage", samplePng(120, 180, Color.CYAN),
                "modelSource", "BUILTIN",
                "prompt", "店内暖光"
        ), owner);
        assertThat(created.ok()).as(created.body().toString()).isTrue();
        long taskId = created.data().path("id").asLong();
        String taskNo = created.data().path("taskNo").asText();
        assertThat(created.data().path("status").asText()).isEqualTo("QUEUED");
        assertThat(taskNo).startsWith("TY");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM msg_outbox WHERE biz_no = ? AND msg_type = 'TRYON_CREATE'",
                Long.class, taskNo)).isEqualTo(1L);

        // 3. 模拟消费者消费处理（含重复消费幂等）
        tryOnAppService.processTask(taskId);
        tryOnAppService.processTask(taskId);

        Api detail = get("/api/v1/tryon/tasks/" + taskId, owner);
        assertThat(detail.ok()).isTrue();
        assertThat(detail.data().path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(detail.data().path("provider").asText()).isEqualTo("demo-composite");
        assertThat(detail.data().path("resultImage").asText()).startsWith("data:image/jpeg;base64,");
    }

    @Test
    void stocktakeListAndSkuFallbackReturnTransferLossAndUserAdmin() {
        String owner = login("13800000001");

        // 盘点列表与按 skuId 盘点
        Api stCreate = post("/api/v1/stocktakes", Map.of("warehouseId", 1), owner);
        assertThat(stCreate.ok()).isTrue();
        String taskNo = stCreate.data().path("taskNo").asText();
        Api stList = get("/api/v1/stocktakes?warehouseId=1", owner);
        assertThat(stList.ok()).isTrue();
        assertThat(stList.data().toString()).contains(taskNo);

        // 查一个 SKU id
        Api search = get("/api/v1/catalog/search?keyword=W26-1003", owner);
        long skuId = search.data().get(0).path("id").asLong();

        Api scanBySku = post("/api/v1/stocktakes/" + taskNo + "/scan", Map.of("skuId", skuId, "qty", 2), owner);
        assertThat(scanBySku.ok()).as(scanBySku.body().toString()).isTrue();

        // 退货与挂账按 skuId 兜底
        Api ret = post("/api/v1/returns", Map.of(
                "warehouseId", 1, "returnType", "RETURN", "restock", true, "reason", "尺码不合",
                "items", List.of(Map.of("skuId", skuId, "qty", 1, "refundAmount", 199.00))
        ), owner);
        assertThat(ret.ok()).as(ret.body().toString()).isTrue();

        Api loss = post("/api/v1/loss-cases", Map.of(
                "skuId", skuId, "warehouseId", 1, "qty", 1, "reason", "测试挂账"
        ), owner);
        assertThat(loss.ok()).as(loss.body().toString()).isTrue();

        // 微信公众号配置查询（匿名可达）
        Api wxCfg = get("/api/v1/auth/wechat/config", null);
        assertThat(wxCfg.ok()).isTrue();
        assertThat(wxCfg.data().path("enabled").asBoolean()).isFalse();

        // 员工管理：新增店员
        jdbc.update("DELETE FROM sys_user WHERE phone = '13900009999'");
        try {
            Api userCreate = post("/api/v1/users", Map.of(
                    "phone", "13900009999", "password", "TestPass1234", "nickname", "新店员", "role", "CLERK"
            ), owner);
            assertThat(userCreate.ok()).as(userCreate.body().toString()).isTrue();
        } finally {
            jdbc.update("DELETE FROM sys_user WHERE phone = '13900009999'");
        }
    }

    private static String samplePng(int w, int h, Color c) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }
}
