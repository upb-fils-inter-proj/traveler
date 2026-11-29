package ro.upb.traveler.tourist.location;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The {@code locations} table: the position history of each user. */
@Repository
class LocationRepository {

  private final JdbcTemplate jdbc;

  LocationRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  void save(UUID userId, LatestPosition fix) {
    jdbc.update(
        "insert into locations (user_id, position, accuracy_m, recorded_at)"
            + " values (?, ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography, ?, ?)",
        userId,
        fix.lon(),
        fix.lat(),
        fix.accuracyM(),
        Timestamp.from(fix.recordedAt()));
  }

  /** The time of the newest history row of the user (uses the index on user and time). */
  Optional<Instant> newestRecordedAt(UUID userId) {
    Timestamp newest =
        jdbc.queryForObject(
            "select max(recorded_at) from locations where user_id = ?", Timestamp.class, userId);
    return Optional.ofNullable(newest).map(Timestamp::toInstant);
  }

  /** Deletes at most {@code limit} rows older than the cutoff and returns how many it deleted. */
  int deleteOlderThan(Instant cutoff, int limit) {
    return jdbc.update(
        "delete from locations where id in"
            + " (select id from locations where recorded_at < ? order by id limit ?)",
        Timestamp.from(cutoff),
        limit);
  }
}
