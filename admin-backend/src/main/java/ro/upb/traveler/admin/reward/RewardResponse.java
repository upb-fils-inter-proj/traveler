package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A reward with its assignments as Traveler Administration sees it. */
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
    List<AssignmentResponse> assignments) {

  public record AssignmentResponse(
      UUID partnerId,
      String storeName,
      String partnerStatus,
      String status,
      String removalReason,
      Instant removedAt,
      UUID removedBy) {

    static AssignmentResponse of(Assignment a) {
      return new AssignmentResponse(
          a.partnerId(),
          a.storeName(),
          a.partnerStatus(),
          a.status(),
          a.removalReason(),
          a.removedAt(),
          a.removedBy());
    }
  }

  public record Page(List<RewardResponse> items) {}

  static RewardResponse of(Reward r, List<Assignment> assignments) {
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
        assignments.stream().map(AssignmentResponse::of).toList());
  }
}
