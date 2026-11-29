package ro.upb.traveler.tourist.rewards;

import java.util.Optional;
import java.util.UUID;

/**
 * The writes of a redemption that are not the voucher itself. Every method runs in the transaction
 * of {@link RedemptionRecorder}.
 */
interface RedemptionStore {

  /** What a finished redemption stored under its idempotency key. */
  record Processed(UUID voucherId, UUID rewardId) {}

  /** Locks the profile row ({@code for update}) and returns the balance; empty without profile. */
  Optional<Integer> lockBalance(UUID userId);

  /** The balance without a lock; 0 without profile. */
  int balance(UUID userId);

  /** Takes the points off the balance; false when it would go below zero. */
  boolean debit(UUID userId, int points);

  /** One negative {@code redemption} row in the points ledger. */
  void writeLedger(UUID userId, int delta, UUID voucherId);

  /** The anonymous {@code redemption} event: reward, store and points, no user. */
  void writeOutboxEvent(UUID rewardId, UUID partnerId, int points);

  Optional<Processed> findProcessed(String key);

  void saveProcessed(String key, Processed processed);
}
