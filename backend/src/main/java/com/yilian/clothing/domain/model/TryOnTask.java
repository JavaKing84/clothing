package com.yilian.clothing.domain.model;

import java.time.LocalDateTime;

/**
 * AI 试衣任务。
 *
 * <p>状态机：QUEUED → RUNNING → SUCCEEDED / FAILED。任务一旦创建就落库，
 * 生成过程崩了也留得下 FAILED 记录——"额度花了但没出图"必须可追溯。</p>
 *
 * <p>图片字段是 data URL（{@code data:image/jpeg;base64,...}），单店量级直接进
 * mediumtext，不引对象存储；到店规模真上来了再换 MinIO，表结构不用动。</p>
 *
 * <p>shopId/operatorId 是记账字段：额度限流按人、列表按门店隔离，都靠它们。</p>
 */
public record TryOnTask(
        long id,
        String taskNo,
        long shopId,
        long operatorId,
        String operatorName,
        Long spuId,
        String spuNo,
        String spuName,
        String garmentSource,
        String modelSource,
        String garmentImage,
        String modelImage,
        String prompt,
        String status,
        String resultImage,
        String errorMsg,
        String provider,
        Long elapsedMs,
        LocalDateTime createTime,
        LocalDateTime finishTime
) {

    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";

    public boolean succeeded() {
        return SUCCEEDED.equals(status);
    }
}