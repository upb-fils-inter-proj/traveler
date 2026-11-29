package ro.upb.traveler.tourist.rewards;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reads and inserts vouchers. Inserting is part of the redemption transaction, see {@link
 * RedemptionRecorder}.
 *
 * <p>TODO(partner scan, spec 3.1.8 and POST /internal/vouchers/redeem, AC-33): the admin backend
 * sends the token hash and the partner id; the tourist backend looks the row up by {@code
 * token_hash} (unique), rejects a voucher of another store, an expired one ({@code expires_at}) or
 * a used one ({@code used_at} not null), and sets {@code used_at} once with {@code update ... where
 * used_at is null}, in one transaction with the idempotency key in {@code processed_requests}. That
 * is a later story; nothing here marks a voucher as used.
 */
interface VoucherRepository {

  void insert(Voucher voucher);

  /** A voucher of this tourist. */
  Optional<Voucher> find(UUID userId, UUID voucherId);

  /** The vouchers of the tourist, newest first. */
  List<Voucher> findByUser(UUID userId);
}
