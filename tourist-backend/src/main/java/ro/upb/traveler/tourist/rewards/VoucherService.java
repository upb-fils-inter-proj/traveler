package ro.upb.traveler.tourist.rewards;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The voucher list of a tourist and the answer of a redemption. */
@Service
class VoucherService {

  private final VoucherRepository vouchers;
  private final VoucherSigner signer;
  private final Clock clock;

  VoucherService(VoucherRepository vouchers, VoucherSigner signer, Clock clock) {
    this.vouchers = vouchers;
    this.signer = signer;
    this.clock = clock;
  }

  VoucherDto toDto(Redemption redemption) {
    return VoucherDto.of(redemption.voucher(), clock.instant(), signer, redemption.pointsBalance());
  }

  /** Newest first. The status follows the dates: a voucher past {@code expiresAt} is expired. */
  List<VoucherDto> list(UUID userId) {
    Instant now = clock.instant();
    return vouchers.findByUser(userId).stream()
        .map(v -> VoucherDto.of(v, now, signer, null))
        .toList();
  }
}
