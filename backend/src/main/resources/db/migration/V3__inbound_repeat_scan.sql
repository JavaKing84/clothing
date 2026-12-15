-- 修改入库明细的唯一约束：允许同单同码重复扫码累加数量
-- 原设计 uk_order_barcode 阻止同单同码重复插入（Q41"不做处理"），
-- 但业务要求"相同商品码再次主动扫码代表再加一件"，改为累加数量。
ALTER TABLE biz_inbound_order_item DROP INDEX uk_order_barcode;
CREATE INDEX idx_order_barcode ON biz_inbound_order_item (order_id, barcode);