package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.resilience.AdminOutage;

/**
 * The last-known copy of the rewards while the admin backend is down: the real client with its
 * timeouts and its circuit breaker, against a server that hangs or refuses. GET /rewards keeps
 * answering within 2 seconds, with the breaker closed and with it open.
 */
class RewardsDuringOutageTest {

  private static final Duration TWO_SECONDS = Duration.ofSeconds(2);

  private final RewardLocation central = RewardFixtures.store(RewardFixtures.CENTRAL, "Central");
  private final RewardCatalog last =
      new RewardCatalog(
          7, List.of(RewardFixtures.reward(UUID.randomUUID(), "Coffee", 150, central)));
  private final RewardCache cache = mock(RewardCache.class);
  private AdminOutage outage;

  @AfterEach
  void stop() {
    if (outage != null) {
      outage.close();
    }
  }

  private RewardCatalogService catalogue(AdminOutage down) {
    outage = down;
    when(cache.fresh()).thenReturn(Optional.empty());
    when(cache.last()).thenReturn(Optional.of(last));
    // No retry backoff here, so that every request reaches the client and the breaker.
    return new RewardCatalogService(down.client(), cache, Duration.ZERO);
  }

  private static Duration time(Runnable action) {
    long start = System.nanoTime();
    action.run();
    return Duration.ofNanos(System.nanoTime() - start);
  }

  @Test
  void aHangingAdminBackendIsAnsweredFromTheLastCopyWithin2SecondsAndTheBreakerOpens() {
    RewardCatalogService service = catalogue(AdminOutage.hanging());

    for (int i = 0; i < 3; i++) {
      assertThat(time(() -> assertThat(service.get()).isSameAs(last))).isLessThan(TWO_SECONDS);
    }
    assertThat(outage.breakerIsOpen()).isTrue();
    int reached = outage.requests();

    Duration openCalls =
        time(() -> {
          for (int i = 0; i < 50; i++) {
            assertThat(service.get()).isSameAs(last);
          }
        });
    assertThat(openCalls).isLessThan(Duration.ofMillis(500));
    assertThat(outage.requests()).isEqualTo(reached);
  }

  @Test
  void theRewardListIsServedWithTheBreakerOpen() {
    RewardCatalogService service = catalogue(AdminOutage.refusing());
    for (int i = 0; i < 5; i++) {
      service.get();
    }
    assertThat(outage.breakerIsOpen()).isTrue();
    RedemptionStore balances = mock(RedemptionStore.class);
    UUID user = UUID.randomUUID();
    when(balances.balance(user)).thenReturn(200);
    RewardService rewards =
        new RewardService(
            service, balances, Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC));

    Duration took =
        time(() -> {
          RewardsDto answer = rewards.list(user);
          assertThat(answer.pointsBalance()).isEqualTo(200);
          assertThat(answer.rewards()).extracting(RewardDto::title).containsExactly("Coffee");
        });

    assertThat(took).isLessThan(TWO_SECONDS);
  }

  @Test
  void withNoLastCopyAtAllTheRequestFailsFastInsteadOfHanging() {
    outage = AdminOutage.refusing();
    when(cache.fresh()).thenReturn(Optional.empty());
    when(cache.last()).thenReturn(Optional.empty());
    RewardCatalogService service = new RewardCatalogService(outage.client(), cache, Duration.ZERO);

    Duration took =
        time(() -> {
          try {
            service.get();
          } catch (RewardsUnavailableException expected) {
            // The caller answers 503.
          }
        });

    assertThat(took).isLessThan(TWO_SECONDS);
  }
}
