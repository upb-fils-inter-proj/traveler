package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RewardTest {

  private final Reward coffee =
      RewardFixtures.reward(
          UUID.randomUUID(),
          "Coffee",
          150,
          RewardFixtures.store(RewardFixtures.CENTRAL, "Central"));

  @Test
  void aBalanceEqualToTheCostIsEnough() {
    assertThat(coffee.isAffordable(150)).isTrue();
    assertThat(coffee.missingPoints(150)).isZero();
  }

  @Test
  void aBalanceAboveTheCostIsEnough() {
    assertThat(coffee.isAffordable(400)).isTrue();
    assertThat(coffee.missingPoints(400)).isZero();
  }

  @Test
  void aBalanceBelowTheCostMissesTheDifference() {
    assertThat(coffee.isAffordable(149)).isFalse();
    assertThat(coffee.missingPoints(149)).isEqualTo(1);
    assertThat(coffee.missingPoints(0)).isEqualTo(150);
  }

  @Test
  void theAvailabilityWindowIsHalfOpen() {
    Instant from = Instant.parse("2026-12-01T00:00:00Z");
    Instant until = Instant.parse("2026-12-31T00:00:00Z");
    Reward windowed =
        new Reward(coffee.id(), "Coffee", "d", 150, 30, from, until, coffee.locations());

    assertThat(windowed.isAvailableAt(from.minusSeconds(1))).isFalse();
    assertThat(windowed.isAvailableAt(from)).isTrue();
    assertThat(windowed.isAvailableAt(until.minusSeconds(1))).isTrue();
    assertThat(windowed.isAvailableAt(until)).isFalse();
  }

  @Test
  void aRewardWithoutBoundsIsAlwaysAvailable() {
    assertThat(coffee.isAvailableAt(Instant.parse("2099-01-01T00:00:00Z"))).isTrue();
  }
}
