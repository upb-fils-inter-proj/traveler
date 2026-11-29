package ro.upb.traveler.tourist.rewards;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Redeems points for a voucher. The reward is read from the cache (60 s, last-known fallback)
 * before the transaction starts, so no database connection waits for the admin backend; the balance
 * check and all writes are in {@link RedemptionRecorder}.
 */
@Service
class RedemptionService {

  static final int MAX_KEY_LENGTH = 128;

  private final RewardCatalogService catalog;
  private final RedemptionRecorder recorder;
  private final VoucherSigner signer;
  private final Clock clock;

  RedemptionService(
      RewardCatalogService catalog,
      RedemptionRecorder recorder,
      VoucherSigner signer,
      Clock clock) {
    this.catalog = catalog;
    this.recorder = recorder;
    this.signer = signer;
    this.clock = clock;
  }

  /**
   * @param idempotencyKey the {@code Idempotency-Key} header, or null; with a key, a retry returns
   *     the first voucher and deducts nothing more
   */
  Redemption redeem(UUID userId, RedeemRequest request, String idempotencyKey) {
    if (request == null || request.rewardId() == null) {
      throw new InvalidRewardRequestException("rewardId is required");
    }
    String key = validKey(idempotencyKey);
    if (!signer.isConfigured()) {
      throw new RedemptionException(RedemptionError.VOUCHERS_NOT_CONFIGURED);
    }

    // A retry is answered first, so it works although the reward changed since.
    Optional<Redemption> replay =
        recorder.replay(userId, request.rewardId(), request.partnerId(), key);
    if (replay.isPresent()) {
      return replay.get();
    }

    Instant now = clock.instant();
    Reward reward =
        catalog
            .get()
            .find(request.rewardId())
            .filter(r -> r.isAvailableAt(now))
            .orElseThrow(() -> new RedemptionException(RedemptionError.REWARD_UNAVAILABLE));
    RewardLocation store = chooseStore(reward, request.partnerId());
    return recorder.record(userId, reward, store, key, now);
  }

  /** The requested store, or the only one; several stores need a choice. */
  static RewardLocation chooseStore(Reward reward, UUID partnerId) {
    if (partnerId != null) {
      return reward
          .location(partnerId)
          .orElseThrow(() -> new RedemptionException(RedemptionError.REWARD_UNAVAILABLE));
    }
    if (reward.locations().size() == 1) {
      return reward.locations().get(0);
    }
    throw new RedemptionException(RedemptionError.PARTNER_REQUIRED);
  }

  private static String validKey(String key) {
    if (key == null) {
      return null;
    }
    String trimmed = key.strip();
    if (trimmed.isEmpty() || trimmed.length() > MAX_KEY_LENGTH) {
      throw new InvalidRewardRequestException(
          "Idempotency-Key must have 1 to " + MAX_KEY_LENGTH + " characters");
    }
    return trimmed;
  }
}
