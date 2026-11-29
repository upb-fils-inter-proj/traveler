package ro.upb.traveler.tourist.danger;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ro.upb.traveler.tourist.danger.AlertsDto.AlertDto;
import ro.upb.traveler.tourist.danger.AlertsDto.Location;
import ro.upb.traveler.tourist.routes.RouteTracker;

/**
 * The alert check the app polls every 15 s during an active route (no WebSocket, to save battery).
 * It reads the stored alerts (table danger_alerts), so it does not wait for the admin backend and
 * is one small indexed query.
 *
 * <p>An alert is returned while its attraction is flagged and is a stop of the active route of
 * today, when it was flagged after {@code since} (after the route was made when there is none).
 * {@code serverTime} is the time of the answer minus {@value #OVERLAP_SECONDS} seconds: an alert is
 * stamped when its transaction starts and becomes visible when it commits, and the small overlap
 * keeps a poll in between from missing it. The app can therefore get an alert twice and shows it
 * once per attraction and {@code flaggedAt}.
 */
@Service
class AlertService {

  static final long OVERLAP_SECONDS = 5;

  private final JdbcClient jdbc;
  private final RouteTracker routes;
  private final Clock clock;

  AlertService(JdbcClient jdbc, RouteTracker routes, Clock clock) {
    this.jdbc = jdbc;
    this.routes = routes;
    this.clock = clock;
  }

  /**
   * Empty when the user has no active route of today (answered as 204). Without {@code since} (the
   * first poll of the app) only the alerts flagged after the route was made are returned, never a
   * warning from before it.
   */
  @Transactional(readOnly = true)
  Optional<AlertsDto> alerts(UUID userId, Instant since) {
    Instant now = clock.instant();
    if (!routes.hasActiveRoute(userId)) {
      return Optional.empty();
    }
    String language =
        jdbc.sql("select language from user_profiles where user_id = :user")
            .param("user", userId)
            .query(String.class)
            .optional()
            .orElse("ro");
    boolean english = "en".equals(language);
    JdbcClient.StatementSpec statement =
        jdbc.sql(
                """
                select a.attraction_id, a.name_ro, a.name_en, a.danger_message, a.danger_radius_m,
                       a.lat, a.lon, a.flagged_at,
                       coalesce((select p.points_awarded from progress p
                                 where p.user_id = :user and p.attraction_id = a.attraction_id
                                   and p.source = 'danger_award'), 0) as points
                from routes r
                join route_stops s on s.route_id = r.id
                join danger_alerts a on a.attraction_id = s.attraction_id and a.cleared_at is null
                where r.user_id = :user and r.status = 'active' and r.route_date = :today
                  and a.flagged_at > %s
                order by a.flagged_at, a.attraction_id
                """
                    .formatted(since == null ? "r.created_at" : ":since"))
            .param("user", userId)
            .param("today", routes.today());
    if (since != null) {
      statement = statement.param("since", Timestamp.from(since));
    }
    List<AlertDto> alerts =
        statement
            .query((rs, row) ->
                new AlertDto(
                    rs.getObject(1, UUID.class),
                    english ? rs.getString(3) : rs.getString(2),
                    rs.getString(4),
                    rs.getInt(5),
                    new Location(rs.getDouble(6), rs.getDouble(7)),
                    rs.getTimestamp(8).toInstant(),
                    rs.getInt(9)))
            .list();
    return Optional.of(new AlertsDto(alerts, now.minus(Duration.ofSeconds(OVERLAP_SECONDS))));
  }
}
