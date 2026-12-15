package com.yilian.clothing.domain.repository;

import com.yilian.clothing.common.PageResult;
import com.yilian.clothing.domain.model.TryOnTask;
import com.yilian.clothing.domain.model.TryOnTaskBrief;

import java.util.Optional;

/** AI 试衣任务仓储。 */
public interface TryOnRepository {

    long insert(TryOnTask task);

    Optional<TryOnTask> findById(long id);

    /** 门店维度分页，按创建时间倒序；不含图片大字段（列表页用）。 */
    PageResult<TryOnTaskBrief> pageBrief(long shopId, int page, int size);

    void markRunning(long id);

    void markSucceeded(long id, String resultImage, String provider, long elapsedMs);

    void markFailed(long id, String errorMsg);

    /** 当日该操作人已成功的任务数（额度限流用）。 */
    long countTodaySucceededByOperator(long operatorId);
}