package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RedemptionServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

  private final RewardCatalogService catalog = mock(RewardCatalogService.class);
  private final RedemptionRecorder recorder = mock(RedemptionRecorder.class);
  private final VoucherSigner signer = new VoucherSigner(RewardFixtures.newKeyPair().getPrivate());
  private final RedemptionService service =
      new RedemptionService(catalog, recorder, signer, Clock.fixed(NOW, ZoneOffset.UTC));

  private final UUID user = UUID.randomUUID();
  private final RewardLocation central = RewardFixtures.store(RewardFixtures.CENTRAL, "Central");
  private final RewardLocation oldTown = RewardFixtures.store(RewardFixtures.OLD_TOWN, "Old Town");
  private final Reward coffee = RewardFixtures.reward(UUID.randomUUID(), "Coffee", 150, central);
  private final Reward shared =
      RewardFixtures.reward(UUID.randomUUID(), "Shared", 50, central, oldTown);
  private final Redemption done = new Redemption(mock(Voucher.class), 10, false);

  private void catalogHas(Reward... rewards) {
    when(catalog.get()).thenReturn(new RewardCatalog(1, List.of(rewards)));
  }

  private static void assertRefused(Runnable call, RedemptionError error) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            RedemptionException.class, e -> assertThat(e.error()).isEqualTo(error));
  }

  @Test
  void aRewardWithOneStoreNeedsNoPartnerId() {
    catalogHas(coffee);
    when(recorder.record(user, coffee, central, null, NOW)).thenReturn(done);

    assertThat(service.redeem(user, new RedeemRequest(coffee.id(), null), null)).isSameAs(done);
  }

  @Test
  void theChosenStoreIsUsed() {
    catalogHas(shared);
    when(recorder.record(user, shared, oldTown, null, NOW)).thenReturn(done);

    assertThat(service.redeem(user, new RedeemRequest(shared.id(), oldTown.partnerId()), null))
        .isSameAs(done);
  }

  @Test
  void aRewardAtSeveralStoresNeedsAPartnerId() {
    catalogHas(shared);

    assertRefused(
        () -> service.redeem(user, new RedeemRequest(shared.id(), null), null),
        RedemptionError.PARTNER_REQUIRED);
    verify(recorder, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void aStoreThatDoesNotOfferTheRewardIsUnavailable() {
    catalogHas(coffee);

    assertRefused(
        () -> service.redeem(user, new RedeemRequest(coffee.id(), UUID.randomUUID()), null),
        RedemptionError.REWARD_UNAVAILABLE);
  }

  @Test
  void aRewardThatIsNotInTheCatalogueIsUnavailable() {
    catalogHas(coffee);

    assertRefused(
        () -> service.redeem(user, new RedeemRequest(UUID.randomUUID(), null), null),
        RedemptionError.REWARD_UNAVAILABLE);
    verify(recorder, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void aRewardOutsideItsWindowIsUnavailable() {
    Reward later =
        new Reward(
            UUID.randomUUID(), "Later", "d", 10, 30, NOW.plusSeconds(60), null, List.of(central));
    catalogHas(later);

    assertRefused(
        () -> service.redeem(user, new RedeemRequest(later.id(), null), null),
        RedemptionError.REWARD_UNAVAILABLE);
  }

  @Test
  void aMissingRewardIdIsABadRequest() {
    assertThatThrownBy(() -> service.redeem(user, new RedeemRequest(null, null), null))
        .isInstanceOf(InvalidRewardRequestException.class);
    assertThatThrownBy(() -> service.redeem(user, null, null))
        .isInstanceOf(InvalidRewardRequestException.class);
    verifyNoInteractions(catalog, recorder);
  }

  @Test
  void aBlankOrTooLongKeyIsABadRequest() {
    assertThatThrownBy(() -> service.redeem(user, new RedeemRequest(coffee.id(), null), "  "))
        .isInstanceOf(InvalidRewardRequestException.class);
    assertThatThrownBy(
            () -> service.redeem(user, new RedeemRequest(coffee.id(), null), "k".repeat(129)))
        .isInstanceOf(InvalidRewardRequestException.class);
    verifyNoInteractions(catalog, recorder);
  }

  @Test
  void aRetryIsAnsweredBeforeTheCatalogueIsAsked() {
    Redemption first = new Redemption(mock(Voucher.class), 0, true);
    when(recorder.replay(user, coffee.id(), null, "k1")).thenReturn(Optional.of(first));

    assertThat(service.redeem(user, new RedeemRequest(coffee.id(), null), "k1")).isSameAs(first);

    verifyNoInteractions(catalog);
    verify(recorder, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void theKeyIsTrimmedAndPassedOn() {
    catalogHas(coffee);
    when(recorder.replay(eq(user), eq(coffee.id()), eq(null), eq("k1")))
        .thenReturn(Optional.empty());
    when(recorder.record(user, coffee, central, "k1", NOW)).thenReturn(done);

    assertThat(service.redeem(user, new RedeemRequest(coffee.id(), null), " k1 ")).isSameAs(done);
  }

  @Test
  void withoutASigningKeyTheAnswerIs503() {
    RedemptionService unconfigured =
        new RedemptionService(catalog, recorder, new VoucherSigner(""), Clock.systemUTC());

    assertRefused(
        () -> unconfigured.redeem(user, new RedeemRequest(coffee.id(), null), null),
        RedemptionError.VOUCHERS_NOT_CONFIGURED);
    verifyNoInteractions(recorder);
  }
}
