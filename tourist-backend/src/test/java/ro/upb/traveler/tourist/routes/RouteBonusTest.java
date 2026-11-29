package ro.upb.traveler.tourist.routes;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RouteBonusTest {

  @Test
  void isHalfOfThePinnedPoints() {
    assertThat(RouteBonus.of(100)).isEqualTo(50);
    assertThat(RouteBonus.of(10 + 20 + 30)).isEqualTo(30);
  }

  @Test
  void roundsDown() {
    assertThat(RouteBonus.of(25)).isEqualTo(12);
    assertThat(RouteBonus.of(1)).isZero();
  }

  @Test
  void zeroPointsGiveNoBonus() {
    assertThat(RouteBonus.of(0)).isZero();
  }
}
