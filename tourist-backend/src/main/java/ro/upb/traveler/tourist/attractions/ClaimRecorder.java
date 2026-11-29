package ro.upb.traveler.tourist.attractions;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ro.upb.traveler.tourist.routes.RouteTracker;

/**
 * Writes a claim: progress, points ledger, balance, route link, route completion and outbox event,
 * all in one transaction. The profile row is locked first, so two scans of the same account run one
 * after the other and the balance always equals the ledger.
 */
@Repository
class ClaimRecorder {

  private final JdbcClient jdbc;
  private final RouteTracker routes;

  ClaimRecorder(JdbcClient jdbc, RouteTracker routes) {
    this.jdbc = jdbc;
    this.routes = routes;
  }

  /**
   * @throws ClaimException ALREADY_CLAIMED when the account has a progress row for the attraction
   *     (also when another scan won the race), PROFILE_INCOMPLETE when there is no profile
   */
  @Transactional
  ClaimResult record(UUID userId, CatalogAttraction attraction, double distanceM) {
    int balance =
        jdbc.sql("select points_balance from user_profiles where user_id = :user for update")
            .param("user", userId)
            .query(Integer.class)
            .optional()
            .orElseThrow(() -> new ClaimException(ClaimError.PROFILE_INCOMPLETE));

    // A stop of today's active route keeps the points pinned when the route was made.
    Optional<RouteTracker.PinnedStop> stop = routes.findStop(userId, attraction.id());
    int points = stop.map(RouteTracker.PinnedStop::points).orElse(attraction.pointValue());
    UUID routeId = stop.map(RouteTracker.PinnedStop::routeId).orElse(null);

    Instant claimedAt =
        jdbc.sql(
                """
                insert into progress (user_id, attraction_id, points_awarded, source, distance_m,
                                      route_id)
                values (:user, :attraction, :points, 'scan', :distance, :route)
                on conflict (user_id, attraction_id) do nothing
                returning claimed_at
                """)
            .param("user", userId)
            .param("attraction", attraction.id())
            .param("points", points)
            .param("distance", (float) distanceM)
            .param("route", routeId)
            .query((rs, row) -> rs.getTimestamp(1).toInstant())
            .optional()
            .orElseThrow(() -> new ClaimException(ClaimError.ALREADY_CLAIMED));

    if (points != 0) {
      jdbc.sql(
              """
              insert into points_ledger (user_id, delta, reason, attraction_id, route_id)
              values (:user, :points, 'claim', :attraction, :route)
              """)
          .param("user", userId)
          .param("points", points)
          .param("attraction", attraction.id())
          .param("route", routeId)
          .update();
    }
    jdbc.sql(
            "update user_profiles set points_balance = points_balance + :points where user_id = :user")
        .param("points", points)
        .param("user", userId)
        .update();

    // The last stop of the route: completes it and adds the 50% bonus (ledger and balance).
    Optional<RouteTracker.Completion> completion =
        routeId == null ? Optional.empty() : routes.onClaimed(userId, routeId);
    int bonus = completion.map(RouteTracker.Completion::bonusPoints).orElse(0);

    // Anonymous: no user id, no route. The sender wraps it with event_id and created_at.
    jdbc.sql(
            """
            insert into outbox_events (type, payload)
            values ('claim', jsonb_build_object(
                'attractionId', cast(:attraction as text),
                'points', cast(:points as integer),
                'claimedAt', cast(:claimedAt as text)))
            """)
        .param("attraction", attraction.id().toString())
        .param("points", points)
        .param("claimedAt", claimedAt.toString())
        .update();

    return new ClaimResult(
        attraction.id(),
        points,
        balance + points + bonus,
        claimedAt,
        completion.isPresent(),
        bonus);
  }
}
