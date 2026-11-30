package ro.upb.traveler.tourist.rewards;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/**
 * A voucher as the app shows it. {@code qrToken} is only present while the voucher can still be
 * used (status {@code issued}). {@code pointsBalance} is only present in the answer of {@code POST
 * /vouchers}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record VoucherDto(
    UUID id,
    UUID rewardId,
    String rewardTitle,
    StoreDto store,
    int pointsSpent,
    VoucherStatus status,
    Instant issuedAt,
    Instant expiresAt,
    Instant usedAt,
    String qrToken,
    Integer pointsBalance) {

  /** The store the voucher is valid at. */
  record StoreDto(UUID partnerId, String name, String address) {}

  static VoucherDto of(Voucher v, Instant now, VoucherSigner signer, Integer pointsBalance) {
    VoucherStatus status = v.statusAt(now);
    return new VoucherDto(
        v.id(),
        v.rewardId(),
        v.rewardTitle(),
        new StoreDto(v.partnerId(), v.partnerName(), v.partnerAddress()),
        v.pointsSpent(),
        status,
        v.issuedAt(),
        v.expiresAt(),
        v.usedAt(),
        status == VoucherStatus.ISSUED ? signer.token(v.id(), v.partnerId(), v.expiresAt()) : null,
        pointsBalance);
  }
}
