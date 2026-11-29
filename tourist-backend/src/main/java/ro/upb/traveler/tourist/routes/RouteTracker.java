package ro.upb.traveler.tourist.routes;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The route side of a claim, called by the claim transaction (it must already be running). It finds
 * the stop of the active route of today with its pinned points, and after the claim has been
 * written it completes the route and pays the bonus when every stop is claimed.
 *
 * <p>A stop counts as claimed when the user has a progress row for its attraction. A danger flag
 * (US-09) awards the points of an unclaimed stop and inserts that progress row ({@code
 * danger_award}), so the stop counts as completed here too: the danger flow finds the stops with
 * {@link #unclaimedStops} and calls {@link #onClaimed} after each award.
 */
@Component
public class RouteTracker {

  /** A stop of the active route and the points pinned when the route was made. */
  public record PinnedStop(UUID routeId, int points) {}

  /** An unclaimed stop of an active route that a danger flag awards. */
  public record DangerStop(UUID userId, UUID routeId, int points) {}

  /** The route was completed by this claim. */
  public record Completion(int bonusPoints) {}

  private record StopRow(UUID attractionId, int points, boolean claimed, int minutes) {}

  private final JdbcClient jdbc;
  private final RouteRepository routes;
  private final RouteEvents events;
  private final Clock clock;

  RouteTracker(JdbcClient jdbc, RouteRepository routes, RouteEvents events, Clock clock) {
    this.jdbc = jdbc;
    this.routes = routes;
    this.events = events;
    this.clock = clock;
  }

  /**
   * The stop of the user's active route of today for this attraction. A route of an earlier day is
   * ended as expired first, so it never matches.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<PinnedStop> findStop(UUID userId, UUID attractionId) {
    var today = RouteService.today(clock);
    routes.expireOld(userId, today);
    return jdbc.sql(
            """
            select r.id, s.pinned_points
            from routes r
            join route_stops s on s.route_id = r.id
            where r.user_id = :user and r.status = 'active' and r.route_date = :today
              and s.attraction_id = :attraction
            """)
        .param("user", userId)
        .param("today", today)
        .param("attraction", attractionId)
        .query((rs, row) -> new PinnedStop(rs.getObject(1, UUID.class), rs.getInt(2)))
        .optional();
  }

  /**
   * The stops for this attraction on active routes of today that their user has not claimed yet,
   * ordered by user id (so concurrent transactions lock accounts in the same order). Routes of an
   * earlier day are expired, so they never match.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public List<DangerStop> unclaimedStops(UUID attractionId) {
    return jdbc.sql(
            """
            select r.user_id, r.id, s.pinned_points
            from routes r
            join route_stops s on s.route_id = r.id
            where r.status = 'active' and r.route_date = :today
              and s.attraction_id = :attraction
              and not exists (
                select 1 from progress p
                where p.user_id = r.user_id and p.attraction_id = s.attraction_id)
            order by r.user_id
            """)
        .param("today", RouteService.today(clock))
        .param("attraction", attractionId)
        .query((rs, row) ->
            new DangerStop(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3)))
        .list();
  }

  /** True when the user has an active route of today. Read only. */
  public boolean hasActiveRoute(UUID userId) {
    return jdbc.sql(
            "select exists (select 1 from routes where user_id = :user and status = 'active'"
                + " and route_date = :today)")
        .param("user", userId)
        .param("today", today())
        .query(Boolean.class)
        .single();
  }

  /** The local date (Europe/Bucharest) of now. */
  public java.time.LocalDate today() {
    return RouteService.today(clock);
  }

  /**
   * True when the attraction is a stop of the user's active route of today (AC-70: such a stop
   * stays claimable after the attraction is closed). Read only: an expired route never matches
   * because its day is not today.
   */
  public boolean isActiveStop(UUID userId, UUID attractionId) {
    return jdbc.sql(
            """
            select exists (
              select 1 from routes r join route_stops s on s.route_id = r.id
              where r.user_id = :user and r.status = 'active' and r.route_date = :today
                and s.attraction_id = :attraction)
            """)
        .param("user", userId)
        .param("today", RouteService.today(clock))
        .param("attraction", attractionId)
        .query(Boolean.class)
        .single();
  }

  /**
   * Call after the progress row of a stop exists. When no stop is left, the route is completed:
   * ledger row {@code route_bonus}, balance, status {@code completed}, outbox event {@code
   * route_completed}. The profile row must already be locked by the caller.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<Completion> onClaimed(UUID userId, UUID routeId) {
    List<StopRow> rows =
        jdbc.sql(
                """
                select s.attraction_id, s.pinned_points, (p.attraction_id is not null) as claimed,
                       r.target_minutes
                from route_stops s
                join routes r on r.id = s.route_id
                left join progress p on p.user_id = :user and p.attraction_id = s.attraction_id
                where s.route_id = :route
                order by s.position
                """)
            .param("user", userId)
            .param("route", routeId)
            .query((rs, row) ->
                new StopRow(
                    rs.getObject(1, UUID.class), rs.getInt(2), rs.getBoolean(3), rs.getInt(4)))
            .list();
    if (rows.isEmpty() || rows.stream().anyMatch(r -> !r.claimed())) {
      return Optional.empty();
    }
    int total = rows.stream().mapToInt(StopRow::points).sum();
    int minutes = rows.get(0).minutes();
    List<UUID> ids = rows.stream().map(StopRow::attractionId).toList();
    int bonus = RouteBonus.of(total);

    int ended =
        jdbc.sql(
                "update routes set status = 'completed', bonus_points = :bonus"
                    + " where id = :route and status = 'active'")
            .param("bonus", bonus)
            .param("route", routeId)
            .update();
    if (ended == 0) {
      return Optional.empty();
    }
    if (bonus != 0) {
      jdbc.sql(
              """
              insert into points_ledger (user_id, delta, reason, route_id)
              values (:user, :bonus, 'route_bonus', :route)
              """)
          .param("user", userId)
          .param("bonus", bonus)
          .param("route", routeId)
          .update();
      jdbc.sql(
              "update user_profiles set points_balance = points_balance + :bonus"
                  + " where user_id = :user")
          .param("bonus", bonus)
          .param("user", userId)
          .update();
    }
    events.completed(ids, minutes, bonus);
    return Optional.of(new Completion(bonus));
  }
}
