-- V9：AI 试衣记录开始执行时间，避免排队时间计入执行超时误杀
ALTER TABLE biz_tryon_task
    ADD COLUMN start_time datetime(3) DEFAULT NULL COMMENT '消费者开始执行时间';
