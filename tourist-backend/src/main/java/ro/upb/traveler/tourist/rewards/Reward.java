package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A reward of the marketplace, as cached from the admin backend. Only active rewards with at least
 * one location are cached. {@code availableFrom} and {@code availableUntil} are optional bounds;
 * they are checked when the reward is read, not when it is cached.
 */
record Reward(
    UUID id,
    String title,
    String description,
    int pointCost,
    int voucherValidDays,
    Instant availableFrom,
    Instant availableUntil,
    List<RewardLocation> locations) {

  boolean isAvailableAt(Instant now) {
    return (availableFrom == null || !now.isBefore(availableFrom))
        && (availableUntil == null || now.isBefore(availableUntil));
  }

  Optional<RewardLocation> location(UUID partnerId) {
    return locations.stream().filter(l -> l.partnerId().equals(partnerId)).findFirst();
  }

  /** Points the tourist still needs; 0 when the balance is enough. */
  int missingPoints(int balance) {
    return Math.max(0, pointCost - balance);
  }

  boolean isAffordable(int balance) {
    return balance >= pointCost;
  }
}
