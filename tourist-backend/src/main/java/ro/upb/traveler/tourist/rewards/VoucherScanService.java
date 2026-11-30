package ro.upb.traveler.tourist.rewards;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ro.upb.traveler.tourist.rewards.VoucherScanException.Reason;

/**
 * The partner scan (AC-33), called by the admin backend through POST /internal/v1/vouchers/redeem.
 *
 * <p>One transaction:
 *
 * <ol>
 *   <li>The token is verified without the database: shape, signature, payload. A token that is not
 *       ours is {@code INVALID_VOUCHER}; a token made for another store is {@code WRONG_STORE}.
 *   <li>The voucher row is found by {@code sha256(token)} and locked ({@code for update}), so two
 *       scans of one voucher run one after the other. No row: {@code INVALID_VOUCHER}.
 *   <li>A retry with a known {@code Idempotency-Key} (saved in {@code processed_requests} by the
 *       first scan) for the same voucher gets the first answer again.
 *   <li>Another store in the row: {@code WRONG_STORE}. Used: {@code VOUCHER_USED} (with {@code
 *       usedAt}). Past {@code expires_at}: {@code VOUCHER_EXPIRED} (with {@code expiresAt}). A used
 *       voucher is reported as used even when it has expired since.
 *   <li>Otherwise {@code used_at} is set once ({@code where used_at is null}) and the key is saved.
 * </ol>
 *
 * The token is never logged. A key that was saved for another voucher does not replay: the scan is
 * treated as a normal one and the old key is kept.
 */
@Service
public class VoucherScanService {

  private final VoucherRepository vouchers;
  private final RedemptionStore store;
  private final VoucherSigner signer;
  private final Clock clock;

  VoucherScanService(
      VoucherRepository vouchers, RedemptionStore store, VoucherSigner signer, Clock clock) {
    this.vouchers = vouchers;
    this.store = store;
    this.signer = signer;
    this.clock = clock;
  }

  /**
   * @param idempotencyKey may be null
   * @throws VoucherScanException INVALID_VOUCHER, WRONG_STORE, VOUCHER_EXPIRED or VOUCHER_USED
   * @throws ResponseStatusException 503 when there is no signing key
   */
  @Transactional
  public ScanResult redeem(String qrToken, UUID partnerId, String idempotencyKey) {
    if (!signer.isConfigured()) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, RedemptionError.VOUCHERS_NOT_CONFIGURED.detail);
    }
    VoucherSigner.Scanned scanned =
        signer.verify(qrToken).orElseThrow(() -> new VoucherScanException(Reason.INVALID_VOUCHER));
    if (!scanned.partnerId().equals(partnerId)) {
      throw new VoucherScanException(Reason.WRONG_STORE);
    }
    Voucher voucher =
        vouchers
            .findByTokenHashForUpdate(VoucherSigner.hash(qrToken))
            .filter(v -> v.id().equals(scanned.voucherId()))
            .orElseThrow(() -> new VoucherScanException(Reason.INVALID_VOUCHER));

    if (idempotencyKey != null) {
      Optional<RedemptionStore.Processed> processed = store.findProcessed(scoped(idempotencyKey));
      if (processed.isPresent()
          && processed.get().voucherId().equals(voucher.id())
          && voucher.usedAt() != null) {
        return result(voucher, voucher.usedAt());
      }
    }
    if (!voucher.partnerId().equals(partnerId)) {
      throw new VoucherScanException(Reason.WRONG_STORE);
    }
    if (voucher.usedAt() != null) {
      throw new VoucherScanException(Reason.VOUCHER_USED, voucher.usedAt());
    }
    // Whole seconds, like the dates of the voucher.
    Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
    if (!now.isBefore(voucher.expiresAt())) {
      throw new VoucherScanException(Reason.VOUCHER_EXPIRED, voucher.expiresAt());
    }
    if (!vouchers.markUsed(voucher.id(), now)) {
      // Cannot happen under the row lock.
      throw new IllegalStateException("The voucher was used under the lock");
    }
    if (idempotencyKey != null) {
      store.saveProcessed(
          scoped(idempotencyKey), new RedemptionStore.Processed(voucher.id(), voucher.rewardId()));
    }
    return result(voucher, now);
  }

  private static ScanResult result(Voucher voucher, Instant usedAt) {
    return new ScanResult(
        voucher.id(),
        voucher.rewardId(),
        voucher.rewardTitle(),
        voucher.pointsSpent(),
        voucher.issuedAt(),
        usedAt);
  }

  /** Scan keys are kept apart from the keys of the redemptions. */
  static String scoped(String idempotencyKey) {
    return "scan:" + idempotencyKey;
  }
}
