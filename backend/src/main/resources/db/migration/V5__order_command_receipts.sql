CREATE TABLE biz_order_command_receipt (
    operator_id BIGINT NOT NULL,
    kind VARCHAR(12) NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_sha CHAR(64) CHARACTER SET ascii NOT NULL,
    order_no VARCHAR(40),
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (operator_id, kind, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
