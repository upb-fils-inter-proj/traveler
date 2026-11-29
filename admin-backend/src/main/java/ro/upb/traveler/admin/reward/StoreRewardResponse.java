package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A reward as the partner of the store sees it. */
public record StoreRewardResponse(
    UUID rewardId,
    String title,
    String description,
    int pointCost,
    int voucherValidDays,
    Instant availableFrom,
    Instant availableUntil,
    String rewardStatus,
    String assignmentStatus,
    String removalReason,
    Instant removedAt) {

  public record Page(List<StoreRewardResponse> items) {}

  static StoreRewardResponse of(RewardRepository.StoreReward s) {
    Reward r = s.reward();
    Assignment a = s.assignment();
    return new StoreRewardResponse(
        r.id(),
        r.title(),
        r.description(),
        r.pointCost(),
        r.voucherValidDays(),
        r.availableFrom(),
        r.availableUntil(),
        r.status(),
        a.status(),
        a.removalReason(),
        a.removedAt());
  }
}
