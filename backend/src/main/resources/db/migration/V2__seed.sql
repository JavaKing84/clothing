-- 公共初始化：基础角色与两个空仓库；不导入账号、商品或库存。
INSERT INTO sys_shop (id, shop_name) VALUES (1, '服装店');

-- 角色权限矩阵（ADR-06）：一条 INSERT 覆盖 OWNER 全部权限码
INSERT INTO sys_role_permission (role, perm_code)
VALUES ('OWNER', 'stock:read'), ('OWNER', 'stock:write'), ('OWNER', 'stock:cost:read'),
       ('OWNER', 'catalog:write'), ('OWNER', 'inbound:create'), ('OWNER', 'sale:create'),
       ('OWNER', 'sale:void'), ('OWNER', 'transfer:write'), ('OWNER', 'stocktake:write'),
       ('OWNER', 'ledger:reverse'), ('OWNER', 'ledger:reverse:self'), ('OWNER', 'report:read'),
       ('OWNER', 'report:profit:read'), ('OWNER', 'export:run'), ('OWNER', 'user:manage'),
       -- 店员：能干活、能看自己的业绩，但看不到进价/利润，不能改商品资料、不能撤销已结账单
       ('CLERK', 'stock:read'), ('CLERK', 'stock:write'), ('CLERK', 'inbound:create'),
       ('CLERK', 'sale:create'), ('CLERK', 'transfer:write'), ('CLERK', 'stocktake:write'),
       ('CLERK', 'ledger:reverse:self'), ('CLERK', 'report:read'), ('CLERK', 'export:run');

INSERT INTO sys_warehouse (id, shop_id, warehouse_no, warehouse_name, is_default)
VALUES (1, 1, 'WH-MAIN', '总店', 1),
       (2, 1, 'WH-SECOND', '分店', 0);
