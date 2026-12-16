package com.yilian.clothing.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yilian.clothing.domain.repository.SupportRepository;
import com.yilian.clothing.infrastructure.mq.OutboxDispatcher;
import com.yilian.clothing.infrastructure.mq.ReportEventListener;
import com.yilian.clothing.infrastructure.mq.StockAlertListener;
import com.yilian.clothing.infrastructure.mq.TryOnWorkerListener;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * 补齐此前未验证的 MQ 发件箱/消费者链路、冲正符号与并发防重入测试。
 */
class MqAndHardeningIT extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SupportRepository supportRepository;

    @Autowired
    ReportEventListener reportEventListener;

    @Autowired
    TryOnWorkerListener tryOnWorkerListener;

    @Autowired
    StockAlertListener stockAlertListener;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void outboxDispatchAndMqConsumersEndToEnd() throws Exception {
        String owner = login("13800000001");
        setStock(BARCODE, 6, owner);

        // 1. 结一笔销售单产生 SALE_PAID 发件箱消息
        Api sale = post("/api/v1/order-commands/sale", Map.of(
                "requestId", UUID.randomUUID().toString(),
                "warehouseId", 1,
                "receivedAmount", "188.50",
                "payType", "WECHAT",
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 1))
        ), owner);
        assertThat(sale.ok()).as(sale.body().toString()).isTrue();
        String orderNo = sale.data().path("orderNo").asText();

        String salePayload = jdbc.queryForObject(
                "SELECT payload FROM msg_outbox WHERE biz_no = ? AND msg_type = 'SALE_PAID'",
                String.class, orderNo);
        assertThat(salePayload).contains(orderNo);

        // 2. 测试 OutboxDispatcher 失败退避（retry_count=1, status=2）与成功投递（status=1）
        RabbitTemplate failingMq = mock(RabbitTemplate.class);
        doThrow(new RuntimeException("broker down")).when(failingMq).convertAndSend(anyString(), anyString(), any(Object.class));
        new OutboxDispatcher(supportRepository, failingMq).dispatch();
        Map<String, Object> failedRow = jdbc.queryForMap(
                "SELECT status, retry_count FROM msg_outbox WHERE biz_no = ? AND msg_type = 'SALE_PAID'", orderNo);
        assertThat(((Number) failedRow.get("status")).intValue()).isEqualTo(2);
        assertThat(((Number) failedRow.get("retry_count")).intValue()).isEqualTo(1);

        // 立刻置回可执行时间再测成功投递
        jdbc.update("UPDATE msg_outbox SET next_retry_at = NOW(3) WHERE biz_no = ?", orderNo);
        RabbitTemplate okMq = mock(RabbitTemplate.class);
        doNothing().when(okMq).convertAndSend(anyString(), anyString(), any(Object.class));
        new OutboxDispatcher(supportRepository, okMq).dispatch();
        Integer sentStatus = jdbc.queryForObject(
                "SELECT status FROM msg_outbox WHERE biz_no = ? AND msg_type = 'SALE_PAID'",
                Integer.class, orderNo);
        assertThat(sentStatus).isEqualTo(1);

        // 3. ReportEventListener 幂等消费：连喂两次只累加 1 次 rpt_daily_sales
        long skuId = objectMapper.readTree(salePayload).path("items").get(0).path("skuId").asLong();
        Integer beforeRptQty = jdbc.queryForObject(
                "SELECT COALESCE((SELECT qty FROM rpt_daily_sales WHERE stat_date = CURDATE() AND sku_id = ?), 0)",
                Integer.class, skuId);
        Message saleMsg = new Message(salePayload.getBytes(StandardCharsets.UTF_8), new MessageProperties());
        reportEventListener.onMessage(saleMsg);
        reportEventListener.onMessage(saleMsg);
        Integer afterRptQty = jdbc.queryForObject(
                "SELECT qty FROM rpt_daily_sales WHERE stat_date = CURDATE() AND sku_id = ?",
                Integer.class, skuId);
        assertThat(afterRptQty - beforeRptQty).isEqualTo(1);

        // 4. TryOnWorkerListener 消费 TRYON_CREATE，校验 start_time 与 attempts
        Api tryon = post("/api/v1/tryon/tasks", Map.of(
                "garmentImage", samplePng(80, 100, Color.MAGENTA),
                "modelImage", samplePng(100, 140, Color.DARK_GRAY),
                "prompt", "MQ消费验证"
        ), owner);
        assertThat(tryon.ok()).as(tryon.body().toString()).isTrue();
        long taskId = tryon.data().path("id").asLong();
        String taskNo = tryon.data().path("taskNo").asText();
        String tryonPayload = jdbc.queryForObject(
                "SELECT payload FROM msg_outbox WHERE biz_no = ? AND msg_type = 'TRYON_CREATE'",
                String.class, taskNo);
        Message tryonMsg = new Message(tryonPayload.getBytes(StandardCharsets.UTF_8), new MessageProperties());
        tryOnWorkerListener.onMessage(tryonMsg);
        tryOnWorkerListener.onMessage(tryonMsg);

        Map<String, Object> taskRow = jdbc.queryForMap(
                "SELECT status, attempts, start_time FROM biz_tryon_task WHERE id = ?", taskId);
        assertThat(taskRow.get("status")).isEqualTo("SUCCEEDED");
        assertThat(((Number) taskRow.get("attempts")).intValue()).isEqualTo(1);
        assertThat(taskRow.get("start_time")).isNotNull();

        // 5. StockAlertListener 消费负库存告警不抛异常
        String alertJson = "{\"type\":\"STOCK_NEGATIVE\",\"spuNo\":\"W26-1003\",\"size\":\"L\",\"color\":\"深蓝\",\"afterQty\":-1,\"operator\":\"测试\",\"reason\":\"单元测试\"}";
        stockAlertListener.onMessage(new Message(alertJson.getBytes(StandardCharsets.UTF_8), new MessageProperties()));
    }

    @Test
    void reverseInboundFlowHasNegativeSignedQtyAndConcurrentSafe() throws Exception {
        String owner = login("13800000001");
        setStock(BARCODE, 4, owner);

        // 做一笔入库 +3
        Api inbound = post("/api/v1/order-commands/inbound", Map.of(
                "requestId", UUID.randomUUID().toString(),
                "warehouseId", 1,
                "supplierId", 1,
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 3, "purchasePrice", "75.00"))
        ), owner);
        assertThat(inbound.ok()).isTrue();
        String inOrderNo = inbound.data().path("orderNo").asText();
        assertThat(stockOf(BARCODE, owner)).isEqualTo(7);

        String flowNo = jdbc.queryForObject(
                "SELECT flow_no FROM inv_stock_flow WHERE biz_no = ? AND flow_type = 1 LIMIT 1",
                String.class, inOrderNo);

        // 8 线程并发撤销同一入库流水：必须恰好 1 次成功、7 次 409，库存回到 4
        int threads = 8;
        List<Api> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<Api>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    return post("/api/v1/ledger/" + flowNo + "/reverse", Map.of("reason", "并发冲正验证"), owner);
                }));
            }
            gate.countDown();
            for (Future<Api> f : futures) {
                results.add(f.get());
            }
        }
        assertThat(results.stream().filter(Api::ok).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r.status() == 409).count()).isEqualTo(threads - 1);
        assertThat(stockOf(BARCODE, owner)).isEqualTo(4);

        // 验证冲正流水的 signed_qty 为负数 -3，且关联了原流水号
        Map<String, Object> revRow = jdbc.queryForMap(
                "SELECT signed_qty, revert_flow_no FROM inv_stock_flow WHERE flow_type = 3 AND revert_flow_no = ?",
                flowNo);
        assertThat(((Number) revRow.get("signed_qty")).intValue()).isEqualTo(-3);
        assertThat(revRow.get("revert_flow_no")).isEqualTo(flowNo);
        assertThat(jdbc.queryForObject("SELECT status FROM inv_stock_flow WHERE flow_no = ?",
                Integer.class, flowNo)).isEqualTo(2);
    }

    @Test
    void concurrentStocktakeFinishAndLossCloseOnlyApplyOnce() throws Exception {
        String owner = login("13800000001");
        setStock(BARCODE, 5, owner);

        // 1. 并发完成同一盘点单
        String taskNo = post("/api/v1/stocktakes", Map.of("warehouseId", 1), owner).data().path("taskNo").asText();
        post("/api/v1/stocktakes/" + taskNo + "/scan", Map.of("barcode", BARCODE, "qty", 6), owner);

        List<Api> finishResults = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<Api>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    return post("/api/v1/stocktakes/" + taskNo + "/finish", null, owner);
                }));
            }
            gate.countDown();
            for (Future<Api> f : futures) {
                finishResults.add(f.get());
            }
        }
        assertThat(finishResults.stream().filter(Api::ok).count()).isEqualTo(1);
        assertThat(finishResults.stream().filter(r -> r.status() == 409).count()).isEqualTo(5);
        assertThat(stockOf(BARCODE, owner)).isEqualTo(6);

        // 2. 并发核销同一挂账单（确认丢失扣 2 件）
        String caseNo = post("/api/v1/loss-cases", Map.of(
                "barcode", BARCODE, "warehouseId", 1, "qty", 2, "reason", "并发核销测试"
        ), owner).data().path("caseNo").asText();

        List<Api> closeResults = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch gate = new CountDownLatch(1);
            List<Future<Api>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    return post("/api/v1/loss-cases/" + caseNo + "/close?deduct=true", null, owner);
                }));
            }
            gate.countDown();
            for (Future<Api> f : futures) {
                closeResults.add(f.get());
            }
        }
        assertThat(closeResults.stream().filter(Api::ok).count()).isEqualTo(1);
        assertThat(closeResults.stream().filter(r -> r.status() == 409).count()).isEqualTo(5);
        assertThat(stockOf(BARCODE, owner)).isEqualTo(4);
    }

    @Test
    void tryOnConcurrentQuotaCannotBeBypassed() throws Exception {
        String owner = login("13800000001");
        String garment = samplePng(60, 80, Color.ORANGE);
        String model = samplePng(80, 100, Color.GRAY);

        // 先清除操作人2今日试衣记录并写入18条QUEUED占位，模拟仅剩2个名额
        jdbc.update("DELETE FROM biz_tryon_task WHERE operator_id = 2 AND create_time >= CURDATE()");
        try {
            for (int i = 0; i < 18; i++) {
                jdbc.update("""
                        INSERT INTO biz_tryon_task (task_no, shop_id, operator_id, operator_name,
                                                    garment_source, model_source, garment_image, model_image, status)
                        VALUES (?, 1, 2, '演示店主二', 'UPLOAD', 'UPLOAD', 'd', 'd', 'QUEUED')
                        """, "TY-QUOTA-" + UUID.randomUUID().toString().substring(0, 12));
            }
            List<Api> results = new ArrayList<>();
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                CountDownLatch gate = new CountDownLatch(1);
                List<Future<Api>> futures = new ArrayList<>();
                for (int i = 0; i < 5; i++) {
                    futures.add(pool.submit(() -> {
                        gate.await();
                        return post("/api/v1/tryon/tasks", Map.of("garmentImage", garment, "modelImage", model), owner);
                    }));
                }
                gate.countDown();
                for (Future<Api> f : futures) {
                    results.add(f.get());
                }
            }
            assertThat(results.stream().filter(Api::ok).count()).isEqualTo(2);
            assertThat(results.stream().filter(r -> r.status() == 429).count()).isEqualTo(3);
        } finally {
            jdbc.update("DELETE FROM biz_tryon_task WHERE operator_id = 2 AND create_time >= CURDATE()");
        }
    }

    @Test
    void nonRestockReturnDeductsRevenueAndOverviewLossScopedByWarehouse() {
        String owner = login("13800000001");
        setStock(BARCODE, 5, owner);

        // 负数退款校验必须 400
        Api negRet = post("/api/v1/returns", Map.of(
                "warehouseId", 1, "returnType", "RETURN", "restock", false, "reason", "非法",
                "items", List.of(Map.of("barcode", BARCODE, "qty", 1, "refundAmount", -10))
        ), owner);
        assertThat(negRet.status()).isEqualTo(400);

        BigDecimal beforeRev = get("/api/v1/reports/overview?warehouseId=1", owner)
                .data().path("todayAmount").decimalValue();

        // restock=false：库存保持5，但净营业额扣减 50 元
        Api ret = post("/api/v1/returns", Map.of(
                "warehouseId", 1, "returnType", "RETURN", "restock", false, "reason", "瑕疵退钱不回架",
                "items", List.of(Map.of("barcode", BARCODE, "qty", 1, "refundAmount", 50))
        ), owner);
        assertThat(ret.ok()).as(ret.body().toString()).isTrue();
        assertThat(stockOf(BARCODE, owner)).isEqualTo(5);
        BigDecimal afterRev = get("/api/v1/reports/overview?warehouseId=1", owner)
                .data().path("todayAmount").decimalValue();
        assertThat(beforeRev.subtract(afterRev)).isEqualByComparingTo("50.00");

        // 挂账按 warehouseId 隔离：在 2 号仓开一笔挂账，1 号仓 pendingLoss 不变
        int wh1Before = get("/api/v1/reports/overview?warehouseId=1", owner).data().path("pendingLoss").asInt();
        int wh2Before = get("/api/v1/reports/overview?warehouseId=2", owner).data().path("pendingLoss").asInt();
        post("/api/v1/loss-cases", Map.of("barcode", BARCODE, "warehouseId", 2, "qty", 1, "reason", "二店挂账"), owner);
        int wh1After = get("/api/v1/reports/overview?warehouseId=1", owner).data().path("pendingLoss").asInt();
        int wh2After = get("/api/v1/reports/overview?warehouseId=2", owner).data().path("pendingLoss").asInt();
        assertThat(wh1After).isEqualTo(wh1Before);
        assertThat(wh2After).isEqualTo(wh2Before + 1);
    }

    @Test
    void endToEndStoreWalkthroughForceSaleOfflineSyncAndWarehouseScoping() {
        String owner = login("13800000001");
        setStock(BARCODE, 1, owner);
        // 先售出 1 件使库存归零
        Api zeroSale = post("/api/v1/order-commands/sale", Map.of(
                "requestId", UUID.randomUUID().toString(),
                "warehouseId", 1,
                "receivedAmount", "200.00",
                "payType", "CASH",
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 1))
        ), owner);
        assertThat(zeroSale.ok()).isTrue();
        assertThat(stockOf(BARCODE, owner)).isZero();

        // 1. 库存为 0 时，通过 order-commands/sale 携带 force=true 强制出库 + 客户电话
        Api forceSale = post("/api/v1/order-commands/sale", Map.of(
                "requestId", UUID.randomUUID().toString(),
                "warehouseId", 1,
                "receivedAmount", "200.00",
                "payType", "CASH",
                "customerName", "林女士",
                "customerPhone", "13987250001",
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 1)),
                "force", true,
                "forceReason", "柜台实物先出"
        ), owner);
        assertThat(forceSale.ok()).as(forceSale.body().toString()).isTrue();
        String forceOrderNo = forceSale.data().path("orderNo").asText();
        assertThat(stockOf(BARCODE, owner)).isEqualTo(-1);

        // 验证小票返回 customerName 与 customerPhone
        Api receipt = get("/api/v1/sales/orders/" + forceOrderNo + "/receipt", owner);
        assertThat(receipt.ok()).isTrue();
        assertThat(receipt.data().path("customerName").asText()).isEqualTo("林女士");
        assertThat(receipt.data().path("customerPhone").asText()).isEqualTo("13987250001");

        // 2. 验证销售单 & 入库单列表严格按 warehouseId 过滤
        Api wh1Sales = get("/api/v1/sales/orders?warehouseId=1", owner);
        assertThat(wh1Sales.data().toString()).contains(forceOrderNo);
        Api wh2Sales = get("/api/v1/sales/orders?warehouseId=2", owner);
        assertThat(wh2Sales.data().toString()).doesNotContain(forceOrderNo);

        Api in2 = post("/api/v1/order-commands/inbound", Map.of(
                "requestId", UUID.randomUUID().toString(),
                "warehouseId", 2,
                "supplierId", 1,
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 2, "purchasePrice", "78.00"))
        ), owner);
        assertThat(in2.ok()).isTrue();
        String inOrder2 = in2.data().path("orderNo").asText();
        assertThat(get("/api/v1/inbound/orders?warehouseId=2", owner).data().toString()).contains(inOrder2);
        assertThat(get("/api/v1/inbound/orders?warehouseId=1", owner).data().toString()).doesNotContain(inOrder2);

        // 3. 离线补传验证：旧版 /sync/batch 明确拦截；新版走整单幂等命令 /order-commands/sale
        setStock(BARCODE, 3, owner);
        String legacyBatchNo = "BAT-" + UUID.randomUUID().toString().substring(0, 8);
        Api legacySync = post("/api/v1/sync/batch", Map.of(
                "batchNo", legacyBatchNo,
                "deviceId", "DEV-WALKTHROUGH",
                "warehouseId", 1,
                "items", List.of(Map.of("clientToken", UUID.randomUUID().toString(),
                        "deviceSeq", 1, "barcode", BARCODE, "scanType", 2, "quantity", 1))
        ), owner);
        assertThat(legacySync.status()).isEqualTo(409);

        String offlineReqId = UUID.randomUUID().toString();
        Map<String, Object> offlineSale = Map.of(
                "requestId", offlineReqId,
                "warehouseId", 1,
                "receivedAmount", "199.00",
                "payType", "WECHAT",
                "lines", List.of(Map.of("barcode", BARCODE, "qty", 1))
        );
        Api synced = post("/api/v1/order-commands/sale", offlineSale, owner);
        assertThat(synced.ok()).as(synced.body().toString()).isTrue();
        assertThat(stockOf(BARCODE, owner)).isEqualTo(2);

        // 断网重连重复补传同一 requestId：完全幂等，返回同一单号且不重复扣库存
        Api replay = post("/api/v1/order-commands/sale", offlineSale, owner);
        assertThat(replay.ok()).isTrue();
        assertThat(replay.data().path("orderNo").asText()).isEqualTo(synced.data().path("orderNo").asText());
        assertThat(stockOf(BARCODE, owner)).isEqualTo(2);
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
