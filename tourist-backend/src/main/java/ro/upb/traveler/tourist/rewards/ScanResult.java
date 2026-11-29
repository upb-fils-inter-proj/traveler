package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.util.UUID;

/** A voucher that the partner scan has just marked as used. No tourist identity. */
public record ScanResult(
    UUID voucherId, String rewardTitle, int pointsSpent, Instant issuedAt, Instant usedAt) {}
