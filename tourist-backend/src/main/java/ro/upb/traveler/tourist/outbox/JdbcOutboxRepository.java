package ro.upb.traveler.tourist.outbox;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcOutboxRepository implements OutboxRepository {

  private final JdbcClient jdbc;

  JdbcOutboxRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<OutboxEvent> lockUnsent(int limit) {
    return jdbc.sql(
            """
            select id, event_id, type, payload::text as payload, created_at
            from outbox_events
            where sent_at is null
            order by id
            limit :limit
            for update skip locked
            """)
        .param("limit", limit)
        .query((rs, row) ->
            new OutboxEvent(
                rs.getLong("id"),
                rs.getObject("event_id", UUID.class),
                rs.getString("type"),
                rs.getString("payload"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  @Override
  public void markSent(Collection<Long> ids) {
    if (ids.isEmpty()) {
      return;
    }
    jdbc.sql("update outbox_events set sent_at = now() where id in (:ids)")
        .param("ids", ids)
        .update();
  }
}
