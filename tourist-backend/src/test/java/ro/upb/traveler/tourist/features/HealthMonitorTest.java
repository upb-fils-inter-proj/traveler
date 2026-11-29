package ro.upb.traveler.tourist.features;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.resilience.Breakers;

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
  private final Probe admin = new Probe(Dependency.ADMIN_BACKEND);
  private final Probe redis = new Probe(Dependency.REDIS);
  private final Probe storage = new Probe(Dependency.OBJECT_STORAGE);
  private final HealthMonitor monitor =
      new HealthMonitor(List.of(admin, redis, storage), breakers, flags);

  private List<String> disabled() {
    List<String> off = new ArrayList<>();
    flags.flags().stream().filter(f -> !f.enabled()).forEach(f -> off.add(f.key()));
    return off;
  }

  private void openBreaker(String name) {
    CircuitBreaker breaker = breakers.circuitBreaker(name);
    breaker.onError(1, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException());
    breaker.onError(1, java.util.concurrent.TimeUnit.MILLISECONDS, new RuntimeException());
    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
  }

  @Test
  void everythingWorkingSwitchesNothingOff() {
    assertThat(monitor.run()).isEmpty();

    assertThat(disabled()).isEmpty();
    assertThat(table.findAll()).isEmpty();
  }

  @Test
  void theAdminBackendDownSwitchesNothingOff() {
    admin.failing.set(true);

    assertThat(monitor.run()).containsExactly(Dependency.ADMIN_BACKEND);

    assertThat(disabled()).isEmpty();
  }

  @Test
  void anOpenAdminBackendBreakerSwitchesNothingOffEither() {
    openBreaker(Breakers.ADMIN_BACKEND);

    assertThat(monitor.run()).contains(Dependency.ADMIN_BACKEND);

    assertThat(disabled()).isEmpty();
  }

  @Test
  void redisDownSwitchesNothingOff() {
    redis.failing.set(true);

    assertThat(monitor.run()).containsExactly(Dependency.REDIS);

    assertThat(disabled()).isEmpty();
  }

  @Test
  void theObjectStorageDownSwitchesNothingOff() {
    storage.failing.set(true);

    assertThat(monitor.run()).containsExactly(Dependency.OBJECT_STORAGE);
    openBreaker(Breakers.OBJECT_STORAGE);
    monitor.run();

    assertThat(disabled()).isEmpty();
  }

  @Test
  void theSmsProviderBreakerOpenSwitchesProfileOffAndOnlyProfile() {
    openBreaker(Breakers.SMS_PROVIDER);

    assertThat(monitor.run()).containsExactly(Dependency.SMS_PROVIDER);

    assertThat(disabled()).containsExactly("profile");
    assertThat(table.row("profile").reason()).isEqualTo("unavailable: sms provider");
  }

  @Test
  void theFlagComesBackWhenTheBreakerIsNotOpenAnyMore() {
    openBreaker(Breakers.SMS_PROVIDER);
    monitor.run();
    assertThat(disabled()).containsExactly("profile");

    // After the open state ends the breaker is half-open: calls are let through as a trial.
    breakers.circuitBreaker(Breakers.SMS_PROVIDER).transitionToHalfOpenState();
    assertThat(monitor.run()).isEmpty();

    assertThat(disabled()).isEmpty();
    assertThat(table.row("profile").enabled()).isTrue();
  }

  @Test
  void aFailingTrialSwitchesItOffAgain() {
    openBreaker(Breakers.SMS_PROVIDER);
    monitor.run();
    breakers.circuitBreaker(Breakers.SMS_PROVIDER).transitionToHalfOpenState();
    monitor.run();
    assertThat(disabled()).isEmpty();

    breakers.circuitBreaker(Breakers.SMS_PROVIDER).transitionToOpenState();
    monitor.run();

    assertThat(disabled()).containsExactly("profile");
  }

  @Test
  void aFlagSetByHandIsNeverChangedByTheMonitor() {
    table.with("profile", true, "manual: forced on");
    table.with("alerts", false, "manual: maintenance");
    openBreaker(Breakers.SMS_PROVIDER);

    monitor.run();

    // The monitor wants profile off (sms provider) and alerts on (nothing is down).
    assertThat(table.row("profile").enabled()).isTrue();
    assertThat(table.row("profile").reason()).isEqualTo("manual: forced on");
    assertThat(table.row("alerts").enabled()).isFalse();
    assertThat(table.row("alerts").reason()).isEqualTo("manual: maintenance");
  }

  @Test
  void aFailureOfTheMonitorItselfDoesNotEscapeTheScheduler() {
    table.breakDatabase(true);
    openBreaker(Breakers.SMS_PROVIDER);

    // Logs a warning and returns; the next run tries again.
    monitor.scheduled();

    table.breakDatabase(false);
    monitor.scheduled();
    assertThat(disabled()).containsExactly("profile");
  }
}
