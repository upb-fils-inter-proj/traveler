package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.util.UUID;

/**
 * A voucher that the partner scan has just marked as used. {@code rewardId} is the reward in the
 * admin backend, for its audit log. No tourist identity.
 */
public record ScanResult(
    UUID voucherId,
    UUID rewardId,
    String rewardTitle,
    int pointsSpent,
    Instant issuedAt,
    Instant usedAt) {}
