package ro.upb.traveler.admin.features;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.admin.resilience.Breakers;
import ro.upb.traveler.admin.testsupport.InMemoryFeatureFlags;

class HealthMonitorTest {

  /** A probe that the test can make fail. */
  private static final class Probe implements DependencyProbe {
    private final Dependency dependency;
    final AtomicBoolean failing = new AtomicBoolean();

    Probe(Dependency dependency) {
      this.dependency = dependency;
    }

    @Override
    public Dependency dependency() {
      return dependency;
    }

    @Override
    public void check() {
      if (failing.get()) {
        throw new IllegalStateException(dependency.label() + " is down");
      }
    }
  }

  private final InMemoryFeatureFlags table = new InMemoryFeatureFlags();
  private final FeatureFlagService flags =
      new FeatureFlagService(table, Clock.systemUTC(), Duration.ZERO);
  private final CircuitBreakerRegistry breakers =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(2)
              .minimumNumberOfCalls(2)
              .waitDurationInOpenState(Duration.ofMinutes(5))
              .build());
  private final Probe tourist = new Probe(Dependency.TOURIST_BACKEND);
  private final Probe authentik = new Probe(Dependency.AUTHENTIK);
  private final Probe storage = new Probe(Dependency.OBJECT_STORAGE);
  private final HealthMonitor monitor =
      new HealthMonitor(List.of(tourist, authentik, storage), breakers, flags);

  private List<String> disabled() {
    List<String> off = new ArrayList<>();
    flags.flags().stream().filter(f -> !f.enabled()).forEach(f -> off.add(f.key()));
    return off;
  }

  private void openBreaker(String name) {
    CircuitBreaker breaker = breakers.circuitBreaker(name);
    breaker.onError(1, TimeUnit.MILLISECONDS, new RuntimeException());
    breaker.onError(1, TimeUnit.MILLISECONDS, new RuntimeException());
    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
  }

  @Test
  void everythingWorkingSwitchesNothingOff() {
    assertThat(monitor.run()).isEmpty();

    assertThat(disabled()).isEmpty();
    assertThat(table.findAll()).isEmpty();
  }

  @Test
  void theTouristBackendDownSwitchesOffTheScannerTheDangerFlagsAndTheUsers() {
    tourist.failing.set(true);

    assertThat(monitor.run()).containsExactly(Dependency.TOURIST_BACKEND);

    assertThat(disabled()).containsExactlyInAnyOrder("scanner", "danger", "users");
    assertThat(table.row("scanner").reason()).isEqualTo("unavailable: tourist backend");
  }

  @Test
  void anOpenTouristBackendBreakerDoesTheSame() {
    openBreaker(Breakers.TOURIST_BACKEND);

    monitor.run();

    assertThat(disabled()).containsExactlyInAnyOrder("scanner", "danger", "users");
  }

  @Test
  void authentikDownSwitchesOffTheStaffPagesOnly() {
    authentik.failing.set(true);

    monitor.run();

    assertThat(disabled()).containsExactly("staff");
  }

  @Test
  void theObjectStorageDownSwitchesOffThePhotosOnly() {
    openBreaker(Breakers.OBJECT_STORAGE);

    monitor.run();

    assertThat(disabled()).containsExactly("photos");
  }

  @Test
  void theFlagsComeBackWhenTheDependencyWorksAgain() {
    tourist.failing.set(true);
    openBreaker(Breakers.TOURIST_BACKEND);
    monitor.run();
    assertThat(disabled()).hasSize(3);

    // Half-open: calls are let through as a trial, and the probe succeeds.
    breakers.circuitBreaker(Breakers.TOURIST_BACKEND).transitionToHalfOpenState();
    tourist.failing.set(false);
    assertThat(monitor.run()).isEmpty();

    assertThat(disabled()).isEmpty();
    assertThat(table.row("scanner").enabled()).isTrue();
  }

  @Test
  void aFlagSetByHandIsNeverChangedByTheMonitor() {
    table.with("scanner", true, "manual: forced on");
    table.with("staff", false, "manual: maintenance");
    tourist.failing.set(true);

    monitor.run();

    assertThat(table.row("scanner").enabled()).isTrue();
    assertThat(table.row("scanner").reason()).isEqualTo("manual: forced on");
    assertThat(table.row("staff").enabled()).isFalse();
    assertThat(table.row("staff").reason()).isEqualTo("manual: maintenance");
    assertThat(table.row("danger").enabled()).isFalse();
  }

  @Test
  void aFailureOfTheMonitorItselfDoesNotEscapeTheScheduler() {
    table.breakDatabase(true);
    tourist.failing.set(true);

    monitor.scheduled();

    table.breakDatabase(false);
    monitor.scheduled();
    assertThat(disabled()).containsExactlyInAnyOrder("scanner", "danger", "users");
  }
}
