package ro.upb.traveler.tourist.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** data_exports: the queue of export requests and their result. */
@Repository
class ExportRepository {

  private static final String SELECT =
      "select id, user_id, status, requested_at, completed_at, expires_at, file_key"
          + " from data_exports";

  private final JdbcClient jdbc;

  ExportRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** The export of the user that is queued or running, if there is one. */
  Optional<ExportRow> findInProgress(UUID userId) {
    return jdbc.sql(SELECT + " where user_id = :id and status in ('queued', 'running')")
        .param("id", userId)
        .query((rs, n) -> map(rs))
        .optional();
  }

  ExportRow insert(UUID userId) {
    return jdbc.sql(
            """
            insert into data_exports (user_id) values (:id)
            returning id, user_id, status, requested_at, completed_at, expires_at, file_key
            """)
        .param("id", userId)
        .query((rs, n) -> map(rs))
        .single();
  }

  /** Newest first. */
  List<ExportRow> listOf(UUID userId) {
    return jdbc.sql(SELECT + " where user_id = :id order by requested_at desc, id")
        .param("id", userId)
        .query((rs, n) -> map(rs))
        .list();
  }

  /** Only the owner finds an export. */
  Optional<ExportRow> find(UUID userId, UUID exportId) {
    return jdbc.sql(SELECT + " where id = :id and user_id = :user")
        .param("id", exportId)
        .param("user", userId)
        .query((rs, n) -> map(rs))
        .optional();
  }

  /**
   * Takes up to {@code limit} queued exports for this instance: status running, one more attempt.
   * Exports of accounts that asked for their deletion are left alone.
   */
  List<ExportRow> claimQueued(int limit) {
    return jdbc.sql(
            """
            update data_exports set status = 'running', started_at = now(), attempts = attempts + 1
            where id in (
              select e.id from data_exports e join app_users u on u.id = e.user_id
              where e.status = 'queued' and u.deletion_requested_at is null
              order by e.requested_at limit :limit
              for update of e skip locked)
            returning id, user_id, status, requested_at, completed_at, expires_at, file_key
            """)
        .param("limit", limit)
        .query((rs, n) -> map(rs))
        .list();
  }

  /** Queues the exports that have been running since before {@code staleBefore} again. */
  int requeueStale(Instant staleBefore) {
    return jdbc.sql(
            "update data_exports set status = 'queued' where status = 'running'"
                + " and started_at < :before")
        .param("before", OffsetDateTime.ofInstant(staleBefore, ZoneOffset.UTC))
        .update();
  }

  void markReady(UUID id, String fileKey, Instant completedAt, Instant expiresAt) {
    jdbc.sql(
            """
            update data_exports
            set status = 'ready', file_key = :key, completed_at = :completed, expires_at = :expires
            where id = :id
            """)
        .param("id", id)
        .param("key", fileKey)
        .param("completed", OffsetDateTime.ofInstant(completedAt, ZoneOffset.UTC))
        .param("expires", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC))
        .update();
  }

  /** Back to queued, or failed after {@code maxAttempts} attempts. */
  void markFailedAttempt(UUID id, int maxAttempts) {
    jdbc.sql(
            "update data_exports set status = case when attempts >= :max then 'failed'"
                + " else 'queued' end where id = :id")
        .param("id", id)
        .param("max", maxAttempts)
        .update();
  }

  /** Ready exports that are expired, and failed ones requested before {@code failedBefore}. */
  List<ExportRow> findToClean(Instant now, Instant failedBefore) {
    return jdbc.sql(
            SELECT
                + " where (status = 'ready' and expires_at <= :now)"
                + " or (status = 'failed' and requested_at < :failedBefore)")
        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
        .param("failedBefore", OffsetDateTime.ofInstant(failedBefore, ZoneOffset.UTC))
        .query((rs, n) -> map(rs))
        .list();
  }

  void delete(UUID id) {
    jdbc.sql("delete from data_exports where id = :id").param("id", id).update();
  }

  private static ExportRow map(ResultSet rs) throws SQLException {
    return new ExportRow(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getString("status"),
        instant(rs, "requested_at"),
        instant(rs, "completed_at"),
        instant(rs, "expires_at"),
        rs.getString("file_key"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
