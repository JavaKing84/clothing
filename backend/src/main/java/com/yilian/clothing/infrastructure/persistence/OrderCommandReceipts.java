package com.yilian.clothing.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OrderCommandReceipts extends JdbcSupport {
    public OrderCommandReceipts(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public Receipt claim(long operator, String kind, String requestId, String hash) {
        update("""
                INSERT INTO biz_order_command_receipt (operator_id, kind, request_id, payload_sha)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE request_id = request_id
                """, operator, kind, requestId, hash);
        return queryOne("""
                SELECT payload_sha, order_no FROM biz_order_command_receipt
                WHERE operator_id = ? AND kind = ? AND request_id = ? FOR UPDATE
                """, (rs, i) -> new Receipt(rs.getString(1), rs.getString(2)), operator, kind, requestId)
                .orElseThrow();
    }

    public void complete(long operator, String kind, String requestId, String orderNo) {
        update("""
                UPDATE biz_order_command_receipt SET order_no = ?
                WHERE operator_id = ? AND kind = ? AND request_id = ?
                """, orderNo, operator, kind, requestId);
    }

    public record Receipt(String payloadHash, String orderNo) {}
}
