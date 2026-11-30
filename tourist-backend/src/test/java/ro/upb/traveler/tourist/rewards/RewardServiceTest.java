package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RewardServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

  private final RewardCatalogService catalog = mock(RewardCatalogService.class);
  private final RedemptionStore balances = mock(RedemptionStore.class);
  private final RewardService service =
      new RewardService(catalog, balances, Clock.fixed(NOW, ZoneOffset.UTC));

  private final UUID user = UUID.randomUUID();
  private final RewardLocation central = RewardFixtures.store(RewardFixtures.CENTRAL, "Central");
  private final Reward coffee = RewardFixtures.reward(UUID.randomUUID(), "Coffee", 150, central);
  private final Reward cake = RewardFixtures.reward(UUID.randomUUID(), "Cake", 60, central);
  private final Reward trip = RewardFixtures.reward(UUID.randomUUID(), "Trip", 900, central);

  @Test
  void everyRewardSaysIfItIsAffordableAndHowManyPointsAreMissing() {
    when(catalog.get()).thenReturn(new RewardCatalog(1, List.of(trip, coffee, cake)));
    when(balances.balance(user)).thenReturn(150);

    RewardsDto result = service.list(user);

    assertThat(result.pointsBalance()).isEqualTo(150);
    assertThat(result.rewards())
        .extracting(RewardDto::title)
        .containsExactly("Cake", "Coffee", "Trip");
    assertThat(result.rewards())
        .extracting(RewardDto::affordable)
        .containsExactly(true, true, false);
    assertThat(result.rewards()).extracting(RewardDto::missingPoints).containsExactly(0, 0, 750);
  }

  @Test
  void theLocationsAreListed() {
    when(catalog.get()).thenReturn(new RewardCatalog(1, List.of(coffee)));
    when(balances.balance(user)).thenReturn(0);

    RewardDto reward = service.list(user).rewards().get(0);

    assertThat(reward.locations()).hasSize(1);
    assertThat(reward.locations().get(0).name()).isEqualTo("Central");
    assertThat(reward.locations().get(0).location().lat()).isEqualTo(45.64);
    assertThat(reward.voucherValidDays()).isEqualTo(30);
  }

  @Test
  void aRewardOutsideItsWindowIsNotShown() {
    Reward expired =
        new Reward(
            UUID.randomUUID(), "Gone", "d", 10, 30, null, NOW.minusSeconds(1), List.of(central));
    when(catalog.get()).thenReturn(new RewardCatalog(1, List.of(expired, cake)));
    when(balances.balance(user)).thenReturn(0);

    assertThat(service.list(user).rewards()).extracting(RewardDto::title).containsExactly("Cake");
  }

  @Test
  void aTouristWithoutPointsSeesEverythingAsUnaffordable() {
    when(catalog.get()).thenReturn(new RewardCatalog(1, List.of(cake)));
    when(balances.balance(user)).thenReturn(0);

    RewardsDto result = service.list(user);

    assertThat(result.pointsBalance()).isZero();
    assertThat(result.rewards().get(0).affordable()).isFalse();
    assertThat(result.rewards().get(0).missingPoints()).isEqualTo(60);
  }
}
