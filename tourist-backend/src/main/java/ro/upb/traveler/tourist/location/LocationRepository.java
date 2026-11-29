package ro.upb.traveler.tourist.location;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code locations} table: the position history of each user. */
@Repository
class LocationRepository {

  private final JdbcClient jdbc;

  LocationRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  void save(UUID userId, LatestPosition fix) {
    jdbc.sql(
            "insert into locations (user_id, position, accuracy_m, recorded_at)"
                + " values (?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?)")
        .params(userId, fix.lon(), fix.lat(), fix.accuracyM(), Timestamp.from(fix.recordedAt()))
        .update();
  }

  /** The time of the newest history row of the user (uses the index on user and time). */
  Optional<Instant> newestRecordedAt(UUID userId) {
    return jdbc.sql(
            "select recorded_at from locations where user_id = ?"
                + " order by recorded_at desc limit 1")
        .param(userId)
        .query(Timestamp.class)
        .optional()
        .map(Timestamp::toInstant);
  }

  /** Deletes at most {@code limit} rows older than the cutoff and returns how many it deleted. */
  int deleteOlderThan(Instant cutoff, int limit) {
    return jdbc.sql(
            "delete from locations where id in"
                + " (select id from locations where recorded_at < ? order by id limit ?)")
        .params(Timestamp.from(cutoff), limit)
        .update();
  }
}
