package com.yilian.clothing.domain.repository;

import com.yilian.clothing.domain.model.InboundOrder;

import java.util.List;
import java.util.Optional;

/** 入库单仓储端口。 */
public interface InboundRepository {

    long insertHeader(String orderNo, long warehouseId, long supplierId, long operatorId,
                      String operatorName, String remark);

    Optional<InboundOrder> findByNo(String orderNo);

    Optional<InboundOrder> findById(long id);

    void lock(String orderNo);

    List<InboundOrder> list(int limit, int offset, Long operatorId, Long warehouseId);

    default List<InboundOrder> list(int limit, int offset, Long operatorId) {
        return list(limit, offset, operatorId, null);
    }

    /**
     * 追加一次主动扫码明细；同码再次扫描是另一条，支持按次撤销。
     */
    boolean appendItem(long orderId, String barcode, long skuId, int qty, java.math.BigDecimal purchasePrice);

    /** 撤销上一件（Q43）：删掉最后插入的一条草稿明细，返回被删的条码。 */
    Optional<String> deleteLastItem(long orderId);

    void refreshTotals(long orderId);

    void markSubmitted(long orderId);

    void cancel(String orderNo);
}
