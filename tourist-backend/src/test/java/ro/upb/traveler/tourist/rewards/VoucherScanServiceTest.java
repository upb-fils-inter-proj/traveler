package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import ro.upb.traveler.tourist.rewards.VoucherScanException.Reason;

class VoucherScanServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00.700Z");
  private static final Instant NOW_SECOND = Instant.parse("2026-12-14T10:00:00Z");

  private final KeyPair keys = RewardFixtures.newKeyPair();
  private final VoucherSigner signer = new VoucherSigner(keys.getPrivate());
  private final InMemoryRedemptionStore db = new InMemoryRedemptionStore();
  private final VoucherScanService service =
      new VoucherScanService(db, db, signer, Clock.fixed(NOW, ZoneOffset.UTC));

  private final UUID store = RewardFixtures.CENTRAL;
  private final UUID otherStore = RewardFixtures.OLD_TOWN;
  private final Instant issuedAt = Instant.parse("2026-12-01T09:30:00Z");

  /** A voucher in the database, and its token. */
  private String issue(UUID partnerId, Instant expiresAt, Instant usedAt) {
    UUID id = UUID.randomUUID();
    String token = signer.token(id, partnerId, expiresAt);
    db.vouchers.put(
        id,
        new Voucher(
            id,
            UUID.randomUUID(),
            UUID.randomUUID(),
            partnerId,
            VoucherSigner.hash(token),
            150,
            issuedAt,
            expiresAt,
            usedAt,
            "Free coffee",
            "Cafe Central",
            "Strada 1"));
    return token;
  }

  private static void assertRefused(Runnable call, Reason reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            VoucherScanException.class, e -> assertThat(e.reason()).isEqualTo(reason));
  }

  @Test
  void aValidVoucherIsMarkedAsUsed() {
    String token = issue(store, NOW.plusSeconds(3600), null);

    ScanResult result = service.redeem(token, store, null);

    assertThat(result.rewardId()).isEqualTo(db.vouchers.get(result.voucherId()).rewardId());
    assertThat(result.rewardTitle()).isEqualTo("Free coffee");
    assertThat(result.pointsSpent()).isEqualTo(150);
    assertThat(result.issuedAt()).isEqualTo(issuedAt);
    assertThat(result.usedAt()).isEqualTo(NOW_SECOND);
    assertThat(db.vouchers.get(result.voucherId()).usedAt()).isEqualTo(NOW_SECOND);
    assertThat(db.writes).containsExactly("lock-voucher", "used");
  }

  @Test
  void aVoucherStaysValidWhenItsRewardIsGone() {
    // The scan reads only the voucher row: the reward may have been deactivated or removed from the
    // store since (the title is a copy), and the voucher still works.
    String token = issue(store, NOW.plusSeconds(3600), null);

    assertThat(service.redeem(token, store, null).rewardTitle()).isEqualTo("Free coffee");
  }

  @Test
  void aSecondScanIsRefusedAsUsedWithTheFirstTime() {
    String token = issue(store, NOW.plusSeconds(3600), null);
    service.redeem(token, store, null);

    assertThatThrownBy(() -> service.redeem(token, store, null))
        .isInstanceOfSatisfying(
            VoucherScanException.class,
            e -> {
              assertThat(e.reason()).isEqualTo(Reason.VOUCHER_USED);
              assertThat(e.at()).isEqualTo(NOW_SECOND);
            });
  }

  @Test
  void anExpiredVoucherIsRefusedWithItsExpiry() {
    Instant expired = NOW.minusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    String token = issue(store, expired, null);

    assertThatThrownBy(() -> service.redeem(token, store, null))
        .isInstanceOfSatisfying(
            VoucherScanException.class,
            e -> {
              assertThat(e.reason()).isEqualTo(Reason.VOUCHER_EXPIRED);
              assertThat(e.at()).isEqualTo(expired);
            });
    assertThat(db.writes).doesNotContain("used");
  }

  @Test
  void aVoucherIsExpiredAtItsExpiryInstant() {
    assertRefused(
        () -> service.redeem(issue(store, NOW_SECOND, null), store, null), Reason.VOUCHER_EXPIRED);
  }

  @Test
  void aUsedVoucherThatHasExpiredSinceIsReportedAsUsed() {
    String token = issue(store, NOW.minusSeconds(3600), NOW.minusSeconds(7200));

    assertRefused(() -> service.redeem(token, store, null), Reason.VOUCHER_USED);
  }

  @Test
  void aVoucherOfAnotherStoreIsRefusedBeforeTheDatabase() {
    String token = issue(otherStore, NOW.plusSeconds(3600), null);

    assertRefused(() -> service.redeem(token, store, null), Reason.WRONG_STORE);
    assertThat(db.writes).isEmpty();
  }

  @Test
  void aSignedVoucherWhoseRowBelongsToAnotherStoreIsRefused() {
    // The row says another store than the signed payload.
    String token = issue(store, NOW.plusSeconds(3600), null);
    UUID id = db.vouchers.keySet().iterator().next();
    Voucher v = db.vouchers.get(id);
    db.vouchers.put(
        id,
        new Voucher(
            id,
            v.userId(),
            v.rewardId(),
            otherStore,
            v.tokenHash(),
            150,
            v.issuedAt(),
            v.expiresAt(),
            null,
            v.rewardTitle(),
            v.partnerName(),
            v.partnerAddress()));

    assertRefused(() -> service.redeem(token, store, null), Reason.WRONG_STORE);
    assertThat(db.vouchers.get(id).usedAt()).isNull();
  }

  @Test
  void aTokenOfOursThatIsNotInTheDatabaseIsInvalid() {
    String token = signer.token(UUID.randomUUID(), store, NOW.plusSeconds(3600));

    assertRefused(() -> service.redeem(token, store, null), Reason.INVALID_VOUCHER);
  }

  @Test
  void aBadSignatureAndGarbageAreInvalid() {
    VoucherSigner other = new VoucherSigner(RewardFixtures.newKeyPair().getPrivate());
    String foreign = other.token(UUID.randomUUID(), store, NOW.plusSeconds(3600));

    assertRefused(() -> service.redeem(foreign, store, null), Reason.INVALID_VOUCHER);
    assertRefused(() -> service.redeem("not a token", store, null), Reason.INVALID_VOUCHER);
    assertRefused(() -> service.redeem("TRVV1.AAAA.BBBB", store, null), Reason.INVALID_VOUCHER);
  }

  @Test
  void aTokenWhoseHashMatchesAnotherVoucherIsInvalid() {
    String token = issue(store, NOW.plusSeconds(3600), null);
    // A row with this hash but another id than the signed one.
    UUID id = db.vouchers.keySet().iterator().next();
    Voucher v = db.vouchers.remove(id);
    UUID other = UUID.randomUUID();
    db.vouchers.put(
        other,
        new Voucher(
            other,
            v.userId(),
            v.rewardId(),
            v.partnerId(),
            v.tokenHash(),
            150,
            v.issuedAt(),
            v.expiresAt(),
            null,
            v.rewardTitle(),
            v.partnerName(),
            v.partnerAddress()));

    assertRefused(() -> service.redeem(token, store, null), Reason.INVALID_VOUCHER);
  }

  @Test
  void theSameKeyAgainReturnsTheFirstAnswerAndWritesNothing() {
    String token = issue(store, NOW.plusSeconds(3600), null);
    ScanResult first = service.redeem(token, store, "scan-1");
    db.writes.clear();

    ScanResult second = service.redeem(token, store, "scan-1");

    assertThat(second).isEqualTo(first);
    assertThat(db.writes).containsExactly("lock-voucher");
    assertThat(db.processed).containsKey(VoucherScanService.scoped("scan-1"));
  }

  @Test
  void aReplayKeepsWorkingAfterTheVoucherHasExpired() {
    String token = issue(store, NOW.plusSeconds(3600), null);
    ScanResult first = service.redeem(token, store, "scan-1");
    VoucherScanService later =
        new VoucherScanService(
            db, db, signer, Clock.fixed(NOW.plusSeconds(10 * 3600), ZoneOffset.UTC));

    assertThat(later.redeem(token, store, "scan-1")).isEqualTo(first);
  }

  @Test
  void anotherKeyOnAUsedVoucherIsRefused() {
    String token = issue(store, NOW.plusSeconds(3600), null);
    service.redeem(token, store, "scan-1");

    assertRefused(() -> service.redeem(token, store, "scan-2"), Reason.VOUCHER_USED);
  }

  @Test
  void aKeyOfAnotherVoucherDoesNotReplay() {
    String first = issue(store, NOW.plusSeconds(3600), null);
    String second = issue(store, NOW.plusSeconds(3600), null);
    service.redeem(first, store, "scan-1");

    ScanResult result = service.redeem(second, store, "scan-1");

    assertThat(result.usedAt()).isEqualTo(NOW_SECOND);
    assertThat(db.vouchers.values()).allMatch(v -> v.usedAt() != null);
  }

  @Test
  void aRefusedScanDoesNotSaveTheKey() {
    String token = issue(otherStore, NOW.plusSeconds(3600), null);

    assertRefused(() -> service.redeem(token, store, "scan-1"), Reason.WRONG_STORE);

    assertThat(db.processed).isEmpty();
  }

  @Test
  void withoutASigningKeyTheAnswerIs503() {
    VoucherScanService unconfigured =
        new VoucherScanService(db, db, new VoucherSigner(""), Clock.fixed(NOW, ZoneOffset.UTC));

    assertThatThrownBy(() -> unconfigured.redeem("TRVV1.A.B", store, null))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
  }
}
