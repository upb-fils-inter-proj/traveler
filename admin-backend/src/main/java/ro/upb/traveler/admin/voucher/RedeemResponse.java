package ro.upb.traveler.admin.voucher;

import java.time.Instant;
import java.util.UUID;

/** A voucher that the scan has just marked as used. */
public record RedeemResponse(
    UUID voucherId, String rewardTitle, int pointsSpent, Instant issuedAt, Instant usedAt) {}
