package com.yilian.clothing.domain.model;

import java.time.LocalDateTime;

/**
 * 试衣任务列表行。刻意不带三个图片大字段：
 * 列表页一屏 20 行，每行拖 2MB base64 会把接口拖成图片服务器。
 */
public record TryOnTaskBrief(
        long id,
        String taskNo,
        String spuNo,
        String spuName,
        String status,
        String errorMsg,
        String provider,
        Long elapsedMs,
        String operatorName,
        LocalDateTime createTime,
        LocalDateTime finishTime
) {
}