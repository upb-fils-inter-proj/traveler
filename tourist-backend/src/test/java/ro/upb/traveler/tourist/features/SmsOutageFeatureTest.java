package ro.upb.traveler.tourist.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.resilience.Breakers;
import ro.upb.traveler.tourist.sms.ResilientSmsVerificationClient;
import ro.upb.traveler.tourist.sms.SmsUnavailableException;
import ro.upb.traveler.tourist.sms.SmsVerificationClient;

/**
 * An SMS outage from the provider call to the flag: failing calls open the breaker, the monitor
 * switches profile off (and only profile), and it comes back once the provider works again.
 */
class SmsOutageFeatureTest {

  private static final String PHONE = "+40721234567";

  private final InMemoryFeatureFlags table = new InMemoryFeatureFlags();
  private final FeatureFlagService flags =
      new FeatureFlagService(table, Clock.systemUTC(), Duration.ZERO);
  private final CircuitBreakerRegistry registry =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(4)
              .minimumNumberOfCalls(3)
              .failureRateThreshold(50)
              .permittedNumberOfCallsInHalfOpenState(2)
              .waitDurationInOpenState(Duration.ofMinutes(5))
              .build());
  private final SmsVerificationClient provider = mock(SmsVerificationClient.class);
  private final ResilientSmsVerificationClient sms =
      new ResilientSmsVerificationClient(
          provider, registry.circuitBreaker(Breakers.SMS_PROVIDER), Duration.ofSeconds(1));
  private final HealthMonitor monitor = new HealthMonitor(List.of(), registry, flags);

  @AfterEach
  void stop() {
    sms.destroy();
  }

  @Test
  void failingSmsCallsSwitchProfileOffAndItComesBack() {
    doThrow(new IllegalStateException("provider down")).when(provider).sendCode(any());
    assertThat(monitor.run()).isEmpty();
    assertThat(flags.isEnabled(Feature.PROFILE)).isTrue();

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> sms.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);
    }
    assertThat(registry.circuitBreaker(Breakers.SMS_PROVIDER).getState())
        .isEqualTo(CircuitBreaker.State.OPEN);

    assertThat(monitor.run()).containsExactly(Dependency.SMS_PROVIDER);
    assertThat(flags.isEnabled(Feature.PROFILE)).isFalse();
    for (Feature other : Feature.values()) {
      if (other != Feature.PROFILE) {
        assertThat(flags.isEnabled(other)).as(other.key()).isTrue();
      }
    }

    // The provider is back. After the wait the breaker lets trial calls through (here: at once).
    doNothing().when(provider).sendCode(any());
    registry.circuitBreaker(Breakers.SMS_PROVIDER).transitionToHalfOpenState();
    assertThat(monitor.run()).isEmpty();
    assertThat(flags.isEnabled(Feature.PROFILE)).isTrue();

    sms.sendCode(PHONE);
    sms.sendCode(PHONE);
    assertThat(registry.circuitBreaker(Breakers.SMS_PROVIDER).getState())
        .isEqualTo(CircuitBreaker.State.CLOSED);
    assertThat(monitor.run()).isEmpty();
    assertThat(flags.isEnabled(Feature.PROFILE)).isTrue();
  }

  @Test
  void aFailingTrialSwitchesProfileOffAgain() {
    doThrow(new IllegalStateException("provider down")).when(provider).sendCode(any());
    registry.circuitBreaker(Breakers.SMS_PROVIDER).transitionToOpenState();
    registry.circuitBreaker(Breakers.SMS_PROVIDER).transitionToHalfOpenState();
    assertThat(monitor.run()).isEmpty();

    assertThatThrownBy(() -> sms.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);
    assertThatThrownBy(() -> sms.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);

    assertThat(monitor.run()).containsExactly(Dependency.SMS_PROVIDER);
    assertThat(flags.isEnabled(Feature.PROFILE)).isFalse();
  }
}
