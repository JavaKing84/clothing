-- AI 试衣（虚拟试穿）：试衣任务表 + 权限码。
-- 任务生命周期：QUEUED → RUNNING → SUCCEEDED / FAILED；图片以 base64 存 mediumtext（单店量级够用，不引对象存储）。

CREATE TABLE biz_tryon_task
(
    id             bigint       NOT NULL AUTO_INCREMENT COMMENT '任务ID',
    task_no        varchar(40)  NOT NULL COMMENT '任务号 TY-yyyymmdd-xxxx',
    shop_id        bigint       NOT NULL COMMENT '门店',
    operator_id    bigint       NOT NULL COMMENT '发起人',
    operator_name  varchar(32)  NOT NULL COMMENT '冗余昵称：人离职后记录仍要显示谁发起的',
    spu_id         bigint       DEFAULT NULL COMMENT '关联款式（可空：也支持传外部服装图）',
    spu_no         varchar(32)  DEFAULT NULL COMMENT '冗余货号',
    spu_name       varchar(128) DEFAULT NULL COMMENT '冗余品名',
    garment_source varchar(16)  NOT NULL COMMENT 'CATALOG 店内款 / UPLOAD 外部上传',
    model_source   varchar(16)  NOT NULL COMMENT 'UPLOAD 上传 / BUILTIN 内置模特',
    garment_image  mediumtext   NOT NULL COMMENT '服装图 data URL',
    model_image    mediumtext   NOT NULL COMMENT '模特/顾客照 data URL',
    prompt         varchar(512) DEFAULT NULL COMMENT '自定义提示词',
    status         varchar(16)  NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED/RUNNING/SUCCEEDED/FAILED',
    result_image   mediumtext   DEFAULT NULL COMMENT '试衣结果图 data URL',
    error_msg      varchar(256) DEFAULT NULL COMMENT '失败原因（截断）',
    provider       varchar(32)  DEFAULT NULL COMMENT '实际使用的模型提供方',
    elapsed_ms     bigint       DEFAULT NULL COMMENT '生成耗时',
    create_time    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    finish_time    datetime(3)  DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_no (task_no),
    KEY idx_shop_time (shop_id, create_time),
    KEY idx_operator (operator_id, create_time)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT 'AI 试衣任务';

-- 试衣权限：店主与店员都能用（店员给顾客演示是高频场景），但额度消耗记在发起人名下。
INSERT INTO sys_role_permission (role, perm_code)
VALUES ('OWNER', 'tryon:use'), ('CLERK', 'tryon:use');