package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A reward as Traveler Administration sees it (read only): the reward and the one store it belongs
 * to. {@code removalReason} and {@code removedAt} are set once the reward is deactivated.
 */
public record RewardResponse(
    UUID id,
    String title,
    String description,
    int pointCost,
    int voucherValidDays,
    Instant availableFrom,
    Instant availableUntil,
    String status,
    long version,
    Instant createdAt,
    Instant updatedAt,
    UUID partnerId,
    String storeName,
    String storeStatus,
    String removalReason,
    Instant removedAt) {

  public record Page(List<RewardResponse> items) {}

  static RewardResponse of(RewardRepository.StoreReward s) {
    Reward r = s.reward();
    Assignment a = s.assignment();
    return new RewardResponse(
        r.id(),
        r.title(),
        r.description(),
        r.pointCost(),
        r.voucherValidDays(),
        r.availableFrom(),
        r.availableUntil(),
        r.status(),
        r.version(),
        r.createdAt(),
        r.updatedAt(),
        r.partnerId(),
        a.storeName(),
        a.partnerStatus(),
        a.removalReason(),
        a.removedAt());
  }
}
