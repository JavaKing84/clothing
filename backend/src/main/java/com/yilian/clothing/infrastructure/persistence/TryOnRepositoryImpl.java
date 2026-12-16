package com.yilian.clothing.infrastructure.persistence;

import com.yilian.clothing.common.PageResult;
import com.yilian.clothing.domain.model.TryOnTask;
import com.yilian.clothing.domain.model.TryOnTaskBrief;
import com.yilian.clothing.domain.repository.TryOnRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class TryOnRepositoryImpl extends JdbcSupport implements TryOnRepository {

    public TryOnRepositoryImpl(JdbcTemplate jdbc) {
        super(jdbc);
    }

    private static final RowMapper<TryOnTask> FULL_MAPPER = (rs, i) -> new TryOnTask(
            rs.getLong("id"),
            rs.getString("task_no"),
            rs.getLong("shop_id"),
            rs.getLong("operator_id"),
            rs.getString("operator_name"),
            rs.getObject("spu_id", Long.class),
            rs.getString("spu_no"),
            rs.getString("spu_name"),
            rs.getString("garment_source"),
            rs.getString("model_source"),
            rs.getString("garment_image"),
            rs.getString("model_image"),
            rs.getString("prompt"),
            rs.getString("status"),
            rs.getString("result_image"),
            rs.getString("error_msg"),
            rs.getString("provider"),
            rs.getObject("elapsed_ms", Long.class),
            toLdt(rs.getTimestamp("create_time")),
            toLdt(rs.getTimestamp("finish_time"))
    );

    private static final RowMapper<TryOnTaskBrief> BRIEF_MAPPER = (rs, i) -> new TryOnTaskBrief(
            rs.getLong("id"),
            rs.getString("task_no"),
            rs.getString("spu_no"),
            rs.getString("spu_name"),
            rs.getString("status"),
            rs.getString("error_msg"),
            rs.getString("provider"),
            rs.getObject("elapsed_ms", Long.class),
            rs.getString("operator_name"),
            toLdt(rs.getTimestamp("create_time")),
            toLdt(rs.getTimestamp("finish_time"))
    );

    /** 列表页专用列：不查 garment_image/model_image/result_image 三个大字段。 */
    private static final String BRIEF_COLUMNS = """
            id, task_no, spu_no, spu_name, status, error_msg, provider, elapsed_ms,
            operator_name, create_time, finish_time
            """;

    private static LocalDateTime toLdt(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }

    @Override
    public long insert(TryOnTask task) {
        return insert("""
                INSERT INTO biz_tryon_task (task_no, shop_id, operator_id, operator_name,
                                            spu_id, spu_no, spu_name, garment_source, model_source,
                                            garment_image, model_image, prompt, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                task.taskNo(), task.shopId(), task.operatorId(), task.operatorName(),
                task.spuId(), task.spuNo(), task.spuName(), task.garmentSource(), task.modelSource(),
                task.garmentImage(), task.modelImage(), task.prompt(), TryOnTask.QUEUED);
    }

    @Override
    public Optional<TryOnTask> findById(long id) {
        return queryOne("SELECT * FROM biz_tryon_task WHERE id = ?", FULL_MAPPER, id);
    }

    @Override
    public PageResult<TryOnTaskBrief> pageBrief(long shopId, int page, int size) {
        long total = queryLong("SELECT COUNT(*) FROM biz_tryon_task WHERE shop_id = ?", shopId);
        List<TryOnTaskBrief> records = queryList(
                "SELECT " + BRIEF_COLUMNS + " FROM biz_tryon_task WHERE shop_id = ? ORDER BY id DESC LIMIT ? OFFSET ?",
                BRIEF_MAPPER, shopId, size, (page - 1) * size);
        return PageResult.of(records, total, page, size);
    }

    @Override
    public void markRunning(long id) {
        update("UPDATE biz_tryon_task SET status = ?, attempts = attempts + 1 WHERE id = ? AND status = ?",
                TryOnTask.RUNNING, id, TryOnTask.QUEUED);
    }

    @Override
    public boolean claimQueued(long id) {
        int rows = update("""
                        UPDATE biz_tryon_task
                        SET status = ?, attempts = attempts + 1, start_time = CURRENT_TIMESTAMP(3)
                        WHERE id = ? AND status = ?
                        """,
                TryOnTask.RUNNING, id, TryOnTask.QUEUED);
        return rows == 1;
    }

    @Override
    public void markSucceeded(long id, String resultImage, String provider, long elapsedMs) {
        update("""
                UPDATE biz_tryon_task SET status = ?, result_image = ?, provider = ?, elapsed_ms = ?,
                                          finish_time = CURRENT_TIMESTAMP(3)
                WHERE id = ?
                """, TryOnTask.SUCCEEDED, resultImage, provider, elapsedMs, id);
    }

    @Override
    public void markFailed(long id, String errorMsg) {
        update("""
                UPDATE biz_tryon_task SET status = ?, error_msg = ?, finish_time = CURRENT_TIMESTAMP(3)
                WHERE id = ?
                """, TryOnTask.FAILED, errorMsg, id);
    }

    @Override
    public int failStuckRunning(int timeoutMinutes) {
        return update("""
                UPDATE biz_tryon_task
                SET status = ?, error_msg = ?, finish_time = CURRENT_TIMESTAMP(3)
                WHERE status = ? AND COALESCE(start_time, create_time) < DATE_SUB(NOW(3), INTERVAL ? MINUTE)
                """, TryOnTask.FAILED, "生成超时，请重试", TryOnTask.RUNNING, timeoutMinutes);
    }

    @Override
    public long countTodaySucceededByOperator(long operatorId) {
        return queryLong("""
                SELECT COUNT(*) FROM biz_tryon_task
                WHERE operator_id = ? AND status = ? AND create_time >= CURDATE()
                """, operatorId, TryOnTask.SUCCEEDED);
    }

    @Override
    public long countTodayOccupiedByOperator(long operatorId) {
        return queryLong("""
                SELECT COUNT(*) FROM biz_tryon_task
                WHERE operator_id = ? AND status IN (?, ?, ?) AND create_time >= CURDATE()
                """, operatorId, TryOnTask.QUEUED, TryOnTask.RUNNING, TryOnTask.SUCCEEDED);
    }

    @Override
    public void lockOperatorQuota(long operatorId) {
        jdbc.queryForList("SELECT id FROM sys_user WHERE id = ? FOR UPDATE", Long.class, operatorId);
    }
}