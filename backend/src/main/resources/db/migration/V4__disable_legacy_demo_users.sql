-- 已有数据库：仅停用密码仍与已公开演示密码哈希完全一致的账号。
-- 保留账号 ID 和既有业务记录；已改密的账号不受影响。
UPDATE sys_user
SET status = 0
WHERE SHA2(password, 256) IN (
    '4a2b6f2c4b4003ad06f96486599ab33505b8a43755fa4c0396bf6468ff958197',
    '70f8f1910b31c55c3cce386b2bc7971ad30b0815489d3efd35f1e5b2da607a77',
    '2bae7ff56cd7a1715aaa821bc514456ccad4a24d00255b23750abffb2db41993',
    '12614358488208ad13382d8d1c25995bce52f1c7ad04c4bfd659f51594f1146d');
