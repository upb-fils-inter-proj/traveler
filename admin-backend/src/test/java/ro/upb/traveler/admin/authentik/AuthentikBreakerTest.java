package ro.upb.traveler.admin.authentik;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.admin.resilience.Breakers;

/**
 * The authentik client with nothing listening: the calls fail, the breaker opens, then it is quick.
 */
class AuthentikBreakerTest {

  private final CircuitBreakerRegistry breakers =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(10)
              .minimumNumberOfCalls(3)
              .failureRateThreshold(50)
              .waitDurationInOpenState(Duration.ofSeconds(30))
              .build());

  private AuthentikClient client() {
    return new AuthentikConfig()
        .authentikClient(
            new AuthentikProperties(
                "http://127.0.0.1:1/api/v3",
                "token",
                null,
                null,
                null,
                "https://auth.example.ro",
                null),
            breakers);
  }

  @Test
  void openBreakerFailsFastAsAnAuthentikException() {
    AuthentikClient authentik = client();
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> authentik.findByUuid("u")).isInstanceOf(AuthentikException.class);
    }
    CircuitBreaker breaker = breakers.circuitBreaker(Breakers.AUTHENTIK);
    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

    long start = System.nanoTime();
    assertThatThrownBy(() -> authentik.namesOfStaff())
        .isInstanceOf(AuthentikException.class)
        .hasMessageContaining("circuit breaker open");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(200));
  }

  @Test
  void theHealthCheckDoesNothingWhileAuthentikIsNotConfigured() {
    AuthentikClient authentik =
        new AuthentikConfig()
            .authentikClient(
                new AuthentikProperties(null, null, null, null, null, null, null), breakers);

    authentik.ping();

    assertThat(breakers.circuitBreaker(Breakers.AUTHENTIK).getMetrics().getNumberOfBufferedCalls())
        .isZero();
  }

  @Test
  void theHealthCheckFailsWhileAuthentikIsDown() {
    assertThatThrownBy(() -> client().ping()).isInstanceOf(AuthentikException.class);
  }
}
