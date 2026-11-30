package ro.upb.traveler.tourist.rewards;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The redemption transaction: points deduction and voucher creation succeed or fail together.
 *
 * <ol>
 *   <li>Lock the profile row ({@code for update}): redemptions and claims of one account run one
 *       after the other, so parallel requests cannot overspend.
 *   <li>A retry with a known {@code Idempotency-Key} returns the first voucher and writes nothing.
 *   <li>Balance below the cost: {@code NOT_ENOUGH_POINTS}; nothing has been written yet.
 *   <li>Voucher (status issued, {@code expires_at} = now + validity, hash of the signed token),
 *       negative ledger row, balance, anonymous outbox event, idempotency record.
 * </ol>
 */
@Component
class RedemptionRecorder {

  private final RedemptionStore store;
  private final VoucherRepository vouchers;
  private final VoucherSigner signer;

  RedemptionRecorder(RedemptionStore store, VoucherRepository vouchers, VoucherSigner signer) {
    this.store = store;
    this.vouchers = vouchers;
    this.signer = signer;
  }

  /**
   * The voucher a request with this key already made, if any. {@code partnerId} may be null.
   *
   * @throws RedemptionException IDEMPOTENCY_KEY_REUSED when the key belongs to another reward or
   *     store
   */
  @Transactional(readOnly = true)
  Optional<Redemption> replay(UUID userId, UUID rewardId, UUID partnerId, String idempotencyKey) {
    if (idempotencyKey == null) {
      return Optional.empty();
    }
    return findReplay(userId, rewardId, partnerId, idempotencyKey);
  }

  /**
   * @param now the time of the request, used in whole seconds
   * @throws RedemptionException NOT_ENOUGH_POINTS (with {@code missingPoints}), PROFILE_INCOMPLETE
   *     or IDEMPOTENCY_KEY_REUSED
   */
  @Transactional
  Redemption record(
      UUID userId, Reward reward, RewardLocation location, String idempotencyKey, Instant now) {
    int balance =
        store
            .lockBalance(userId)
            .orElseThrow(() -> new RedemptionException(RedemptionError.PROFILE_INCOMPLETE));

    if (idempotencyKey != null) {
      Optional<Redemption> replay =
          findReplay(userId, reward.id(), location.partnerId(), idempotencyKey);
      if (replay.isPresent()) {
        return replay.get();
      }
    }

    int cost = reward.pointCost();
    if (!reward.isAffordable(balance)) {
      throw new RedemptionException(
          RedemptionError.NOT_ENOUGH_POINTS,
          Map.of(
              "pointCost", cost,
              "pointsBalance", balance,
              "missingPoints", reward.missingPoints(balance)));
    }

    // Whole seconds, so the token made again from the stored row is the same.
    Instant issuedAt = now.truncatedTo(ChronoUnit.SECONDS);
    Instant expiresAt = issuedAt.plus(Duration.ofDays(reward.voucherValidDays()));
    UUID id = UUID.randomUUID();
    String token = signer.token(id, location.partnerId(), expiresAt);
    Voucher voucher =
        new Voucher(
            id,
            userId,
            reward.id(),
            location.partnerId(),
            VoucherSigner.hash(token),
            cost,
            issuedAt,
            expiresAt,
            null,
            reward.title(),
            location.name(),
            location.address());
    vouchers.insert(voucher);
    store.writeLedger(userId, -cost, id);
    if (!store.debit(userId, cost)) {
      // Cannot happen under the row lock; it would roll everything back.
      throw new IllegalStateException("The balance changed under the lock");
    }
    store.writeOutboxEvent(reward.id(), location.partnerId(), cost);
    if (idempotencyKey != null) {
      store.saveProcessed(
          scoped(userId, idempotencyKey), new RedemptionStore.Processed(id, reward.id()));
    }
    return new Redemption(voucher, balance - cost, false);
  }

  private Optional<Redemption> findReplay(
      UUID userId, UUID rewardId, UUID partnerId, String idempotencyKey) {
    Optional<RedemptionStore.Processed> processed =
        store.findProcessed(scoped(userId, idempotencyKey));
    if (processed.isEmpty()) {
      return Optional.empty();
    }
    Voucher first = vouchers.find(userId, processed.get().voucherId()).orElse(null);
    if (first == null) {
      // The voucher is gone (account data deleted): treat the key as unused.
      return Optional.empty();
    }
    if (!first.rewardId().equals(rewardId)
        || (partnerId != null && !first.partnerId().equals(partnerId))) {
      throw new RedemptionException(RedemptionError.IDEMPOTENCY_KEY_REUSED);
    }
    return Optional.of(new Redemption(first, store.balance(userId), true));
  }

  /** Keys are per tourist, so one tourist's key never answers for another. */
  static String scoped(UUID userId, String idempotencyKey) {
    return "redeem:" + userId + ":" + idempotencyKey;
  }
}
