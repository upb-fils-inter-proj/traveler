package ro.upb.traveler.admin.inbox;

import java.time.LocalDate;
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
   * Adds one redemption and its points to the row of the reward and the store of that day
   * (stats_reward_daily).
   *
   * @return false when the reward or the store does not exist (nothing is counted)
   */
  boolean addRedemption(UUID rewardId, UUID partnerId, int points, LocalDate day);
}
