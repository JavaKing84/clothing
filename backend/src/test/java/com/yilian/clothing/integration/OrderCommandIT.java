package com.yilian.clothing.integration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class OrderCommandIT extends IntegrationTestSupport {
    private static final String RECEIVE = "/api/v1/order-commands/inbound";
    private static final String SELL = "/api/v1/order-commands/sale";

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void receiveAndSellInSelectedWarehouseWithIdempotentReceiptsAndActualRevenue() {
        String owner = login("13800000000");
        String clerk = login("13900000001");
        int first = stock(BARCODE, 1, owner);
        int second = stock(BARCODE, 2, owner);
        var line = Map.of("barcode", BARCODE, "qty", 1, "purchasePrice", "80.25");
        var receiveId = UUID.randomUUID();
        var receive = Map.of("requestId", receiveId, "warehouseId", 2, "supplierId", 1, "lines", List.of(line));
        Api accepted = post(RECEIVE, receive, owner);
        assertThat(accepted.ok()).as(accepted.body().toString()).isTrue();
        assertThat(post(RECEIVE, receive, owner).data()).isEqualTo(accepted.data());
        assertThat(stock(BARCODE, 1, owner)).isEqualTo(first);
        assertThat(stock(BARCODE, 2, owner)).isEqualTo(second + 1);
        assertThat(post(RECEIVE, Map.of("requestId", receiveId, "warehouseId", 1, "supplierId", 1,
                "lines", List.of(line)), owner).status()).isEqualTo(409);

        var sale = Map.of("requestId", UUID.randomUUID(), "warehouseId", 2, "receivedAmount", "199.53",
                "payType", "WECHAT", "lines", List.of(Map.of("barcode", BARCODE, "qty", 1)));
        Api paid = post(SELL, sale, clerk);
        assertThat(paid.ok()).as(paid.body().toString()).isTrue();
        assertThat(post(SELL, sale, clerk).data()).isEqualTo(paid.data());
        String orderNo = paid.data().path("orderNo").asText();
        assertThat(stock(BARCODE, 2, owner)).isEqualTo(second);
        assertThat(jdbc.queryForObject("""
                SELECT SUM(sale_price) FROM inv_stock_flow WHERE biz_no = ?
                """, java.math.BigDecimal.class, orderNo)).isEqualByComparingTo("199.53");
        assertThat(jdbc.queryForObject("""
                SELECT purchase_price FROM inv_stock_flow WHERE biz_no = ? AND flow_type = 2
                """, java.math.BigDecimal.class, orderNo)).isEqualByComparingTo("80.25");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM msg_outbox WHERE biz_no = ? AND msg_type = 'SALE_PAID'",
                Long.class, orderNo)).isEqualTo(1L);
        var clerkOrder = get("/api/v1/sales/orders/" + orderNo, clerk);
        assertThat(clerkOrder.data().path("costAmount").isMissingNode()).isTrue();
        assertThat(clerkOrder.data().path("items").get(0).path("costPrice").isNull()).isTrue();
        assertThat(get("/api/v1/sales/orders/" + orderNo, login("13900000002")).status()).isEqualTo(404);
        assertThat(get("/api/v1/reports/overview?warehouseId=2", clerk).status()).isEqualTo(403);
        var ownReport = get("/api/v1/reports/by-clerk?warehouseId=2", clerk);
        assertThat(ownReport.ok()).as(ownReport.body().toString()).isTrue();
        assertThat(ownReport.data()).hasSize(1);
        assertThat(ownReport.data().get(0).path("qty").asInt()).isEqualTo(1);
        assertThat(ownReport.data().get(0).path("amount").asText()).isEqualTo("199.53");
        assertThat(ownReport.data().get(0).path("profit").isNull()).isTrue();
    }

    @Test
    void concurrentConfirmedOrdersCannotBothSellLastPiece() throws Exception {
        String owner = login("13800000000");
        String clerk = login("13900000001");
        setStock(BARCODE, 1, owner);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new java.util.concurrent.CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return post(SELL, sale(), owner); });
            var second = executor.submit(() -> { start.await(); return post(SELL, sale(), clerk); });
            start.countDown();
            var a = first.get();
            var b = second.get();
            assertThat(List.of(a.code(), b.code())).containsExactlyInAnyOrder(0, 1001);
        }
        assertThat(stock(BARCODE, 1, owner)).isZero();
    }

    @Test
    void rejectedSecondLineRollsBackStockAndDoesNotKeepReceipt() {
        String token = login("13800000000");
        setStock(BARCODE, 5, token);
        var id = UUID.randomUUID();
        Api rejected = post(SELL, Map.of("requestId", id, "warehouseId", 1, "receivedAmount", "200",
                "payType", "CASH", "lines", List.of(Map.of("barcode", BARCODE, "qty", 1),
                        Map.of("barcode", "UNKNOWN-IT-0", "qty", 1))), token);
        assertThat(rejected.code()).isEqualTo(2003);
        assertThat(stock(BARCODE, 1, token)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM biz_order_command_receipt WHERE request_id = ?",
                Long.class, id.toString())).isZero();
        assertThat(get("/api/v1/stock/matrix?warehouseId=1&keyword=W26-1003&color=%E6%B7%B1%E8%93%9D", token)
                .data().path("rows").size()).isPositive();
    }

    @Test
    void undoLastInboundScanKeepsTheEarlierSameBarcodeAndDoesNotExposeCost() {
        String clerk = login("13900000001");
        var draft = post("/api/v1/inbound/orders", Map.of("warehouseId", 1, "supplierId", 1), clerk);
        assertThat(draft.ok()).as(draft.body().toString()).isTrue();
        String path = "/api/v1/inbound/orders/" + draft.data().path("orderNo").asText();
        var a = post(path + "/items", Map.of("barcode", BARCODE, "qty", 1, "purchasePrice", "70"), clerk);
        var b = post(path + "/items", Map.of("barcode", BARCODE, "qty", 3, "purchasePrice", "80"), clerk);
        assertThat(a.ok() && b.ok()).isTrue();
        assertThat(b.data().path("totalQty").asInt()).isEqualTo(4);
        assertThat(b.data().path("totalCost").isNull()).isTrue();
        Api undone = call("DELETE", path + "/items/last", null, clerk);
        assertThat(undone.data().path("totalQty").asInt()).isEqualTo(1);
        var detail = get(path, clerk).data();
        assertThat(detail.has("totalCost")).isFalse();
        assertThat(detail.path("items").get(0).has("purchasePrice")).isFalse();
    }

    private Map<?, ?> sale() {
        return Map.of("requestId", UUID.randomUUID(), "warehouseId", 1, "receivedAmount", "200",
                "payType", "CASH", "lines", List.of(Map.of("barcode", BARCODE, "qty", 1)));
    }

    private int stock(String code, int warehouse, String token) {
        return get("/api/v1/catalog/barcode/" + code + "?warehouseId=" + warehouse, token).data().path("stockQty").asInt();
    }
}
