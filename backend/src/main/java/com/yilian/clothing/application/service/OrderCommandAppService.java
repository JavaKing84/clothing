package com.yilian.clothing.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yilian.clothing.common.BizException;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.infrastructure.persistence.OrderCommandReceipts;
import com.yilian.clothing.infrastructure.security.AuthContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

@Service
public class OrderCommandAppService {
    private final OrderCommandReceipts receipts;
    private final InboundAppService inbound;
    private final SaleAppService sale;
    private final ObjectMapper json;

    public OrderCommandAppService(OrderCommandReceipts receipts, InboundAppService inbound,
                                  SaleAppService sale, ObjectMapper json) {
        this.receipts = receipts;
        this.inbound = inbound;
        this.sale = sale;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Confirmed receive(Receive cmd) {
        long operator = AuthContext.current().id();
        var receipt = claim(operator, "INBOUND", cmd.requestId(), cmd);
        if (receipt.orderNo() != null) return new Confirmed(receipt.orderNo());
        var order = inbound.create(new InboundAppService.CreateCmd(cmd.warehouseId(), cmd.supplierId(), cmd.remark(),
                cmd.lines().stream()
                        .map(l -> new InboundAppService.ItemCmd(l.barcode(), l.skuId(), l.qty(), l.purchasePrice()))
                        .toList()));
        inbound.submit(order.orderNo());
        receipts.complete(operator, "INBOUND", cmd.requestId(), order.orderNo());
        return new Confirmed(order.orderNo());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Confirmed sell(Sell cmd) {
        long operator = AuthContext.current().id();
        var receipt = claim(operator, "SALE", cmd.requestId(), cmd);
        if (receipt.orderNo() != null) return new Confirmed(receipt.orderNo());
        var order = sale.open(cmd.warehouseId(), cmd.remark());
        for (int i = 0; i < cmd.lines().size(); i++) {
            Line l = cmd.lines().get(i);
            sale.addItem(order.orderNo(), l.barcode(), l.skuId(), l.qty(),
                    java.util.UUID.nameUUIDFromBytes((operator + ":" + cmd.requestId() + ":" + i)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),
                    cmd.force(), cmd.force() ? (cmd.forceReason() == null || cmd.forceReason().isBlank()
                            ? "柜台实物在店强制出库" : cmd.forceReason().strip()) : null);
        }
        sale.checkout(order.orderNo(), new SaleAppService.CheckoutCmd(cmd.receivedAmount(), null,
                cmd.payType(), cmd.customerName(), cmd.customerPhone(), cmd.remark()));
        receipts.complete(operator, "SALE", cmd.requestId(), order.orderNo());
        return new Confirmed(order.orderNo());
    }

    private OrderCommandReceipts.Receipt claim(long operator, String kind, String requestId, Object cmd) {
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(cmd)));
        } catch (Exception e) {
            throw new IllegalStateException("无法计算单据校验值", e);
        }
        var receipt = receipts.claim(operator, kind, requestId, hash);
        if (!hash.equals(receipt.payloadHash())) {
            throw BizException.of(ResultCode.CONFLICT, "这笔单据已提交，内容与原单不同，请查看原单");
        }
        return receipt;
    }

    public record Confirmed(String orderNo) {}
    public record Receive(String requestId, long warehouseId, long supplierId, String remark, List<Line> lines) {}
    public record Sell(String requestId, long warehouseId, BigDecimal receivedAmount, String payType,
                       String customerName, String customerPhone, String remark, List<Line> lines,
                       boolean force, String forceReason) {
        public Sell(String requestId, long warehouseId, BigDecimal receivedAmount, String payType,
                    String customerName, String customerPhone, String remark, List<Line> lines) {
            this(requestId, warehouseId, receivedAmount, payType, customerName, customerPhone, remark, lines,
                    false, null);
        }
    }
    public record Line(String barcode, Long skuId, int qty, BigDecimal purchasePrice) {}
}
