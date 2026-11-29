package ro.upb.traveler.tourist.routes;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables routes and route_stops. */
@Repository
class RouteRepository {

  /** An active route with its stops; a stop is claimed when the user has a progress row for it. */
  record StoredRoute(
      UUID id,
      int targetMinutes,
      Integer totalMinutes,
      LocalDate routeDate,
      List<StoredStop> stops) {}

  record StoredStop(
      UUID attractionId,
      int position,
      int pinnedPoints,
      String name,
      Double lat,
      Double lon,
      boolean claimed) {}

  private final JdbcClient jdbc;

  RouteRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Locks the profile row, the same lock a claim takes, so a claim and a new route take turns. */
  void lockProfile(UUID userId) {
    jdbc.sql("select 1 from user_profiles where user_id = :user for update")
        .param("user", userId)
        .query(Integer.class)
        .optional();
  }

  /** Ends the active route of an earlier day as expired; no penalty. */
  int expireOld(UUID userId, LocalDate today) {
    return jdbc.sql(
            """
            update routes set status = 'expired'
            where user_id = :user and status = 'active' and route_date < :today
            """)
        .param("user", userId)
        .param("today", today)
        .update();
  }

  /** Ends the active route with a status (dismissed); true when there was one. */
  boolean endActive(UUID userId, String status) {
    return jdbc.sql(
                "update routes set status = :status where user_id = :user and status = 'active'")
            .param("status", status)
            .param("user", userId)
            .update()
        > 0;
  }

  Optional<StoredRoute> findActive(UUID userId) {
    return jdbc.sql(
            """
            select id, target_minutes, total_minutes, route_date
            from routes where user_id = :user and status = 'active'
            """)
        .param("user", userId)
        .query((rs, row) ->
            new StoredRoute(
                rs.getObject("id", UUID.class),
                rs.getInt("target_minutes"),
                (Integer) rs.getObject("total_minutes"),
                rs.getObject("route_date", LocalDate.class),
                List.of()))
        .optional()
        .map(r ->
            new StoredRoute(
                r.id(), r.targetMinutes(), r.totalMinutes(), r.routeDate(), stops(userId, r)));
  }

  private List<StoredStop> stops(UUID userId, StoredRoute route) {
    return jdbc.sql(
            """
            select s.position, s.attraction_id, s.pinned_points, s.pinned_name, s.lat, s.lon,
                   (p.attraction_id is not null) as claimed
            from route_stops s
            left join progress p on p.user_id = :user and p.attraction_id = s.attraction_id
            where s.route_id = :route
            order by s.position
            """)
        .param("user", userId)
        .param("route", route.id())
        .query((rs, row) ->
            new StoredStop(
                rs.getObject("attraction_id", UUID.class),
                rs.getInt("position"),
                rs.getInt("pinned_points"),
                rs.getString("pinned_name"),
                (Double) rs.getObject("lat"),
                (Double) rs.getObject("lon"),
                rs.getBoolean("claimed")))
        .list();
  }

  void insert(
      UUID routeId,
      UUID userId,
      int minutes,
      int totalMinutes,
      LocalDate day,
      java.time.Instant createdAt,
      List<RouteStop> stops) {
    jdbc.sql(
            """
            insert into routes (id, user_id, target_minutes, total_minutes, route_date, created_at)
            values (:id, :user, :minutes, :total, :day, :createdAt)
            """)
        .param("createdAt", java.sql.Timestamp.from(createdAt))
        .param("id", routeId)
        .param("user", userId)
        .param("minutes", minutes)
        .param("total", totalMinutes)
        .param("day", day)
        .update();
    for (RouteStop s : stops) {
      jdbc.sql(
              """
              insert into route_stops (route_id, position, attraction_id, pinned_points,
                                       pinned_name, lat, lon)
              values (:route, :position, :attraction, :points, :name, :lat, :lon)
              """)
          .param("route", routeId)
          .param("position", s.order())
          .param("attraction", s.attractionId())
          .param("points", s.pinnedPoints())
          .param("name", s.name())
          .param("lat", s.lat())
          .param("lon", s.lon())
          .update();
    }
  }
}
