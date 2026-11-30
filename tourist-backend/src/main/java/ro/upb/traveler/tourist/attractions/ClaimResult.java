package ro.upb.traveler.tourist.attractions;

import java.time.Instant;
import java.util.UUID;

/**
 * Answer of {@code POST /claims}: the points of the claim and the balance after it (the route bonus
 * included). {@code routeCompleted} is true when this claim was the last stop of the active route;
 * then {@code bonusPoints} is the 50% bonus that was added, so the app can show the completion
 * screen. Both are new fields: clients that ignore them keep working.
 */
record ClaimResult(
    UUID attractionId,
    int pointsAwarded,
    int pointsBalance,
    Instant claimedAt,
    boolean routeCompleted,
    int bonusPoints) {

  ClaimResult(UUID attractionId, int pointsAwarded, int pointsBalance, Instant claimedAt) {
    this(attractionId, pointsAwarded, pointsBalance, claimedAt, false, 0);
  }
}
