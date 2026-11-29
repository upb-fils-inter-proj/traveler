package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.util.UUID;

/**
 * A row of {@code vouchers}: a reward redeemed at one partner store. Only the hash of the QR token
 * is stored ({@link VoucherSigner}). {@code rewardTitle}, {@code partnerName} and {@code
 * partnerAddress} are copied when the voucher is issued, so the voucher still says what it is for
 * after the reward is deactivated or the store removes it.
 *
 * <p>The status is not stored: a voucher is used when {@code usedAt} is set and expired when {@code
 * expiresAt} has passed ("vouchers become invalid based on their dates").
 */
record Voucher(
    UUID id,
    UUID userId,
    UUID rewardId,
    UUID partnerId,
    byte[] tokenHash,
    int pointsSpent,
    Instant issuedAt,
    Instant expiresAt,
    Instant usedAt,
    String rewardTitle,
    String partnerName,
    String partnerAddress) {

  VoucherStatus statusAt(Instant now) {
    if (usedAt != null) {
      return VoucherStatus.USED;
    }
    return now.isBefore(expiresAt) ? VoucherStatus.ISSUED : VoucherStatus.EXPIRED;
  }
}
