package ro.upb.traveler.tourist.danger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ro.upb.traveler.tourist.attractions.DangerCatalog;
import ro.upb.traveler.tourist.routes.RouteTracker;

/**
 * The transaction of a danger flag (spec 4.2): stores the alert and, for every tourist whose active
 * route has the attraction as a stop they have not claimed, writes the award: progress row (source
 * {@code danger_award}), ledger row with the points pinned in the route, balance, and the
 * completion of the route with its bonus when this was the last stop (the same rules as a claim,
 * through {@link RouteTracker#onClaimed}). It is safe to repeat: the alert row is locked by the
 * first statement, and a stop that already has a progress row is never awarded again.
 *
 * <p>No {@code claim} event goes to the outbox: a danger award is not a visit, so it must not count
 * as a check-in in the statistics. The {@code route_completed} event is written by the tracker.
 */
@Repository
class DangerRecorder {

  private final JdbcClient jdbc;
  private final RouteTracker routes;

  DangerRecorder(JdbcClient jdbc, RouteTracker routes) {
    this.jdbc = jdbc;
    this.routes = routes;
  }

  /** The alert row as stored. */
  record Stored(boolean active, String message, int radiusM) {}

  @Transactional(readOnly = true)
  Optional<Stored> stored(UUID attractionId) {
    return jdbc.sql(
            "select cleared_at is null, danger_message, danger_radius_m"
                + " from danger_alerts where attraction_id = :id")
        .param("id", attractionId)
        .query((rs, row) -> new Stored(rs.getBoolean(1), rs.getString(2), rs.getInt(3)))
        .optional();
  }

  /** Clears the alert; no points are taken back. */
  @Transactional
  void clear(UUID attractionId, Instant now) {
    jdbc.sql(
            "update danger_alerts set cleared_at = :now"
                + " where attraction_id = :id and cleared_at is null")
        .param("now", java.sql.Timestamp.from(now))
        .param("id", attractionId)
        .update();
  }

  /** Stores the alert and awards the points; returns who got what. */
  @Transactional
  List<Award> flag(DangerCatalog.State state, Instant now) {
    // flagged_at moves only when the flag is new or its warning changed, so polling clients see
    // an alert once and a repeated call changes nothing.
    jdbc.sql(
            """
            insert into danger_alerts (attraction_id, name_ro, name_en, lat, lon, danger_message,
                                       danger_radius_m, flagged_at)
            values (:id, :nameRo, :nameEn, :lat, :lon, :message, :radius, :now)
            on conflict (attraction_id) do update set
              name_ro = excluded.name_ro,
              name_en = excluded.name_en,
              lat = excluded.lat,
              lon = excluded.lon,
              flagged_at = case
                  when danger_alerts.cleared_at is not null
                    or danger_alerts.danger_message <> excluded.danger_message
                    or danger_alerts.danger_radius_m <> excluded.danger_radius_m
                  then excluded.flagged_at else danger_alerts.flagged_at end,
              danger_message = excluded.danger_message,
              danger_radius_m = excluded.danger_radius_m,
              cleared_at = null
            """)
        .param("id", state.attractionId())
        .param("nameRo", state.nameRo())
        .param("nameEn", state.nameEn())
        .param("lat", state.lat())
        .param("lon", state.lon())
        .param("message", state.message() == null ? "" : state.message())
        .param("radius", state.radiusM())
        .param("now", java.sql.Timestamp.from(now))
        .update();

    List<Award> awards = new ArrayList<>();
    for (RouteTracker.DangerStop stop : routes.unclaimedStops(state.attractionId())) {
      // The same lock as a claim, so a scan and a danger award of one account take turns.
      boolean hasProfile =
          jdbc.sql("select 1 from user_profiles where user_id = :user for update")
              .param("user", stop.userId())
              .query(Integer.class)
              .optional()
              .isPresent();
      if (!hasProfile) {
        continue;
      }
      boolean inserted =
          jdbc.sql(
                      """
                      insert into progress (user_id, attraction_id, points_awarded, source, route_id)
                      values (:user, :attraction, :points, 'danger_award', :route)
                      on conflict (user_id, attraction_id) do nothing
                      """)
                  .param("user", stop.userId())
                  .param("attraction", state.attractionId())
                  .param("points", stop.points())
                  .param("route", stop.routeId())
                  .update()
              > 0;
      if (!inserted) {
        continue; // claimed by a scan after the stops were read
      }
      if (stop.points() != 0) {
        jdbc.sql(
                """
                insert into points_ledger (user_id, delta, reason, attraction_id, route_id)
                values (:user, :points, 'danger_award', :attraction, :route)
                """)
            .param("user", stop.userId())
            .param("points", stop.points())
            .param("attraction", state.attractionId())
            .param("route", stop.routeId())
            .update();
        jdbc.sql(
                "update user_profiles set points_balance = points_balance + :points"
                    + " where user_id = :user")
            .param("points", stop.points())
            .param("user", stop.userId())
            .update();
      }
      // The stop counts as completed: the last one completes the route and pays the bonus.
      routes.onClaimed(stop.userId(), stop.routeId());
      awards.add(new Award(stop.userId(), stop.points()));
    }
    return awards;
  }
}
