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

    /** 原子抢占队列任务：只有 QUEUED 能进入 RUNNING，防 MQ 重复投递导致重复生成。 */
    boolean claimQueued(long id);

    void markSucceeded(long id, String resultImage, String provider, long elapsedMs);

    void markFailed(long id, String errorMsg);

    /** 将长时间卡在 RUNNING 的孤儿任务标为 FAILED，防止状态永远卡住。 */
    int failStuckRunning(int timeoutMinutes);

    /** 当日该操作人已成功的任务数（额度限流用）。 */
    long countTodaySucceededByOperator(long operatorId);

    /** 当日占用额度的任务数（QUEUED/RUNNING/SUCCEEDED），防异步队列并发刷爆额度。 */
    long countTodayOccupiedByOperator(long operatorId);

    /** 锁定操作人行序列化额度检查与入队。 */
    void lockOperatorQuota(long operatorId);
}