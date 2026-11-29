package ro.upb.traveler.admin.inbox;

import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

public interface InboxRepository {

  /**
   * Records the id of an event.
   *
   * @return false when the id was already recorded, so the event must not be counted again
   */
  boolean record(UUID eventId, String type);

  /**
   * Adds one claim to the attraction's row of that day.
   *
   * @return false when the attraction does not exist (nothing is counted)
   */
  boolean addClaim(UUID attractionId, LocalDate day);

  /**
   * Adds one route inclusion to the row of each attraction for that day. Attractions that do not
   * exist are skipped.
   *
   * @param attractionIds distinct ids
   * @return how many attractions were counted
   */
  int addRouteInclusions(Collection<UUID> attractionIds, LocalDate day);

  /** Adds one generated or completed route to the row of that day. */
  void addRoute(boolean completed, LocalDate day);

  /**
   * Adds one redemption and the points spent to the row of the reward and store for that day.
   *
   * @return false when the reward or the store does not exist (nothing is counted)
   */
  boolean addRedemption(UUID rewardId, UUID partnerId, int points, LocalDate day);
}
