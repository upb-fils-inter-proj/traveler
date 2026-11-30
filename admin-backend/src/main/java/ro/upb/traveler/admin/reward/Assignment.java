package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.UUID;

/** A row of reward_assignments with the name and status of the store. */
public record Assignment(
    UUID rewardId,
    UUID partnerId,
    String storeName,
    String partnerStatus,
    String status,
    String removalReason,
    Instant removedAt,
    UUID removedBy) {

  public static final String ACTIVE = "active";
  public static final String REMOVED = "removed";

  public boolean active() {
    return ACTIVE.equals(status);
  }
}
