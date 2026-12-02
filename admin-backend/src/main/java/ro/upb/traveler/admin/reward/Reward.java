package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.UUID;

/**
 * A row of rewards. Every reward belongs to exactly one store ({@code partnerId}). Rewards are
 * never deleted: they are deactivated.
 */
public record Reward(
    UUID id,
    UUID partnerId,
    String title,
    String description,
    int pointCost,
    int voucherValidDays,
    Instant availableFrom,
    Instant availableUntil,
    boolean active,
    long version,
    Instant createdAt,
    Instant updatedAt) {

  public static final String ACTIVE = "active";
  public static final String DEACTIVATED = "deactivated";

  public String status() {
    return active ? ACTIVE : DEACTIVATED;
  }

  public Reward withContent(
      String title,
      String description,
      int pointCost,
      int voucherValidDays,
      Instant availableFrom,
      Instant availableUntil) {
    return new Reward(
        id,
        partnerId,
        title,
        description,
        pointCost,
        voucherValidDays,
        availableFrom,
        availableUntil,
        active,
        version,
        createdAt,
        updatedAt);
  }

  public Reward withActive(boolean newActive) {
    return new Reward(
        id,
        partnerId,
        title,
        description,
        pointCost,
        voucherValidDays,
        availableFrom,
        availableUntil,
        newActive,
        version,
        createdAt,
        updatedAt);
  }

  public Reward withVersion(long newVersion) {
    return new Reward(
        id,
        partnerId,
        title,
        description,
        pointCost,
        voucherValidDays,
        availableFrom,
        availableUntil,
        active,
        newVersion,
        createdAt,
        updatedAt);
  }
}
