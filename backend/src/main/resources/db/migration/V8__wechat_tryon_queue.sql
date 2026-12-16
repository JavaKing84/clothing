-- V8：微信公众号绑定 + AI 试衣异步队列化
--
-- 1) 公众号网页授权（snsapi_base）只拿得到 openid。openid 绑定到已有员工账号后，
--    在微信里打开公众号菜单即可免密登录；未绑定时仍需手机号+密码登录一次完成绑定。
ALTER TABLE sys_user
    ADD COLUMN wx_openid varchar(64) DEFAULT NULL COMMENT '微信公众号 openid（网页授权绑定，可空）',
    ADD UNIQUE KEY uk_wx_openid (wx_openid);

-- 2) 试衣改为 RabbitMQ 异步：接口只入队，消费者并发生成；前端轮询任务状态。
--    attempts 记录被消费次数，防止坏消息无限重投；status+create_time 索引给超时清扫用。
ALTER TABLE biz_tryon_task
    ADD COLUMN attempts int NOT NULL DEFAULT 0 COMMENT '已尝试生成次数',
    ADD KEY idx_status_time (status, create_time);

-- 3) 款式主图：供 AI 试衣选店内款时自动带出服装图（免重复拍照上传）
ALTER TABLE cat_spu
    ADD COLUMN cover_image mediumtext DEFAULT NULL COMMENT '款式实拍图 data URL（AI 试衣默认服装图）';
