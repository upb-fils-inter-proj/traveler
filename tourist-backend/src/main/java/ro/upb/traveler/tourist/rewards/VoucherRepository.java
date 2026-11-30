package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads and inserts vouchers, and marks them as used by the partner scan. Inserting is part of the
 * redemption transaction, see {@link RedemptionRecorder}; marking is part of {@link
 * VoucherScanService}.
 */
interface VoucherRepository {

  void insert(Voucher voucher);

  /** A voucher of this tourist. */
  Optional<Voucher> find(UUID userId, UUID voucherId);

  /** The vouchers of the tourist, newest first. */
  List<Voucher> findByUser(UUID userId);

  /**
   * The voucher with this token hash, with its row locked ({@code for update}) until the end of the
   * transaction: two scans of one voucher run one after the other.
   */
  Optional<Voucher> findByTokenHashForUpdate(byte[] tokenHash);

  /** Sets {@code used_at} once ({@code where used_at is null}); false when it was already set. */
  boolean markUsed(UUID voucherId, Instant usedAt);
}
