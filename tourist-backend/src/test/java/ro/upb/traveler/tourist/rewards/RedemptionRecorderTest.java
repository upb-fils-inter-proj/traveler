package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RedemptionRecorderTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00.789Z");

  private final KeyPair keys = RewardFixtures.newKeyPair();
  private final VoucherSigner signer = new VoucherSigner(keys.getPrivate());
  private final InMemoryRedemptionStore db = new InMemoryRedemptionStore();
  private final RedemptionRecorder recorder = new RedemptionRecorder(db, db, signer);

  private final UUID user = UUID.randomUUID();
  private final RewardLocation central = RewardFixtures.store(RewardFixtures.CENTRAL, "Central");
  private final Reward coffee = RewardFixtures.reward(UUID.randomUUID(), "Coffee", 150, central);

  @Test
  void enoughPointsMakeAVoucherAndDeductThePoints() {
    db.balances.put(user, 200);

    Redemption result = recorder.record(user, coffee, central, null, NOW);

    assertThat(result.pointsBalance()).isEqualTo(50);
    assertThat(result.replayed()).isFalse();
    assertThat(db.balances.get(user)).isEqualTo(50);
    Voucher voucher = db.vouchers.get(result.voucher().id());
    assertThat(voucher.userId()).isEqualTo(user);
    assertThat(voucher.rewardId()).isEqualTo(coffee.id());
    assertThat(voucher.partnerId()).isEqualTo(central.partnerId());
    assertThat(voucher.pointsSpent()).isEqualTo(150);
    assertThat(voucher.rewardTitle()).isEqualTo("Coffee");
    assertThat(voucher.partnerName()).isEqualTo("Central");
    assertThat(voucher.usedAt()).isNull();
    assertThat(db.ledger).hasSize(1);
    assertThat(db.ledger.get(0)[0]).isEqualTo(-150);
  }

  @Test
  void theVoucherExpiresAfterTheValidityOfTheRewardInWholeSeconds() {
    db.balances.put(user, 200);

    Voucher voucher = recorder.record(user, coffee, central, null, NOW).voucher();

    assertThat(voucher.issuedAt()).isEqualTo(Instant.parse("2026-12-14T10:00:00Z"));
    assertThat(voucher.expiresAt()).isEqualTo(Instant.parse("2027-01-13T10:00:00Z"));
    assertThat(voucher.statusAt(NOW)).isEqualTo(VoucherStatus.ISSUED);
  }

  @Test
  void theStoredHashIsTheHashOfTheTokenTheAppGets() {
    db.balances.put(user, 200);

    Voucher voucher = recorder.record(user, coffee, central, null, NOW).voucher();

    String token = signer.token(voucher.id(), voucher.partnerId(), voucher.expiresAt());
    assertThat(voucher.tokenHash()).isEqualTo(VoucherSigner.hash(token));
  }

  @Test
  void theOutboxEventHasTheRewardTheStoreAndNoUser() {
    db.balances.put(user, 200);

    recorder.record(user, coffee, central, null, NOW);

    assertThat(db.outbox).containsExactly(java.util.List.of(coffee.id(), central.partnerId()));
  }

  @Test
  void notEnoughPointsRefuseWithTheMissingPointsAndWriteNothing() {
    db.balances.put(user, 100);

    assertThatThrownBy(() -> recorder.record(user, coffee, central, null, NOW))
        .isInstanceOfSatisfying(
            RedemptionException.class,
            e -> {
              assertThat(e.error()).isEqualTo(RedemptionError.NOT_ENOUGH_POINTS);
              assertThat(e.properties())
                  .containsEntry("missingPoints", 50)
                  .containsEntry("pointCost", 150)
                  .containsEntry("pointsBalance", 100);
            });

    assertThat(db.changes()).isEmpty();
    assertThat(db.balances.get(user)).isEqualTo(100);
  }

  @Test
  void aTouristWithoutProfileIsRefused() {
    assertThatThrownBy(() -> recorder.record(user, coffee, central, null, NOW))
        .isInstanceOfSatisfying(
            RedemptionException.class,
            e -> assertThat(e.error()).isEqualTo(RedemptionError.PROFILE_INCOMPLETE));
    assertThat(db.changes()).isEmpty();
  }

  @Test
  void theProfileIsLockedBeforeAnythingElse() {
    db.balances.put(user, 200);

    recorder.record(user, coffee, central, "k1", NOW);

    assertThat(db.writes)
        .containsExactly("lock", "voucher", "ledger", "debit", "outbox", "processed");
  }

  @Test
  void aRetryWithTheSameKeyReturnsTheFirstVoucherAndDeductsNothing() {
    db.balances.put(user, 200);
    Redemption first = recorder.record(user, coffee, central, "k1", NOW);
    db.writes.clear();

    Redemption retry = recorder.record(user, coffee, central, "k1", NOW.plusSeconds(5));

    assertThat(retry.replayed()).isTrue();
    assertThat(retry.voucher()).isEqualTo(first.voucher());
    assertThat(db.balances.get(user)).isEqualTo(50);
    assertThat(db.vouchers).hasSize(1);
    assertThat(db.changes()).isEmpty();
  }

  @Test
  void aRetryAfterTheBalanceDroppedStillReturnsTheFirstVoucher() {
    db.balances.put(user, 150);
    Redemption first = recorder.record(user, coffee, central, "k1", NOW);

    Redemption retry = recorder.record(user, coffee, central, "k1", NOW);

    assertThat(retry.voucher().id()).isEqualTo(first.voucher().id());
    assertThat(retry.pointsBalance()).isZero();
  }

  @Test
  void theSameKeyForAnotherRewardIsRefused() {
    db.balances.put(user, 500);
    recorder.record(user, coffee, central, "k1", NOW);
    Reward cake = RewardFixtures.reward(UUID.randomUUID(), "Cake", 50, central);

    assertThatThrownBy(() -> recorder.record(user, cake, central, "k1", NOW))
        .isInstanceOfSatisfying(
            RedemptionException.class,
            e -> assertThat(e.error()).isEqualTo(RedemptionError.IDEMPOTENCY_KEY_REUSED));
    assertThat(db.balances.get(user)).isEqualTo(350);
  }

  @Test
  void theSameKeyOfAnotherTouristIsNotARetry() {
    UUID other = UUID.randomUUID();
    db.balances.put(user, 200);
    db.balances.put(other, 200);
    recorder.record(user, coffee, central, "k1", NOW);

    Redemption second = recorder.record(other, coffee, central, "k1", NOW);

    assertThat(second.replayed()).isFalse();
    assertThat(db.vouchers).hasSize(2);
    assertThat(db.balances.get(other)).isEqualTo(50);
  }

  @Test
  void withoutAKeyEveryCallMakesAVoucher() {
    db.balances.put(user, 300);

    recorder.record(user, coffee, central, null, NOW);
    recorder.record(user, coffee, central, null, NOW);

    assertThat(db.vouchers).hasSize(2);
    assertThat(db.balances.get(user)).isZero();
  }

  @Test
  void replayDoesNotWriteAnything() {
    db.balances.put(user, 200);
    recorder.record(user, coffee, central, "k1", NOW);
    db.writes.clear();

    assertThat(recorder.replay(user, coffee.id(), null, "k1")).isPresent();
    assertThat(recorder.replay(user, coffee.id(), null, "other")).isEmpty();
    assertThat(recorder.replay(user, coffee.id(), null, null)).isEmpty();
    assertThat(db.writes).isEmpty();
  }
}
