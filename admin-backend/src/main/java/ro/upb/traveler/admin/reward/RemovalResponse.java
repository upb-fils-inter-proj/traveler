package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An entry of the removal history. */
public record RemovalResponse(
    UUID rewardId,
    String rewardTitle,
    UUID partnerId,
    String storeName,
    String reason,
    Instant removedAt,
    RemovedBy removedBy) {

  /** The staff member who removed the reward; null fields when the account is unknown. */
  public record RemovedBy(UUID id, String email, String role) {}

  public record Page(List<RemovalResponse> items) {}
}
