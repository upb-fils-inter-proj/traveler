package ro.upb.traveler.admin.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.admin.resilience.Breakers;

/**
 * The object storage with nothing listening: the calls fail, the breaker opens, then it is quick.
 */
class S3BreakerTest {

  private final CircuitBreakerRegistry breakers =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(10)
              .minimumNumberOfCalls(3)
              .failureRateThreshold(50)
              .waitDurationInOpenState(Duration.ofSeconds(30))
              .build());

  @Test
  void openBreakerAnswersUnavailableWithoutAConnection() {
    S3PhotoStorage storage =
        new S3PhotoStorage(
            new S3Properties("http://127.0.0.1:1", "us-east-1", "photos", "key", "secret"),
            breakers);
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> storage.get("a/b.webp"))
          .isInstanceOf(StorageUnavailableException.class);
    }
    assertThat(breakers.circuitBreaker(Breakers.OBJECT_STORAGE).getState())
        .isEqualTo(CircuitBreaker.State.OPEN);

    long start = System.nanoTime();
    assertThatThrownBy(() -> storage.put("a/b.webp", new byte[] {1}))
        .isInstanceOf(StorageUnavailableException.class);
    assertThatThrownBy(storage::ping).isInstanceOf(StorageUnavailableException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(200));
    storage.destroy();
  }

  @Test
  void theHealthCheckDoesNothingWhileTheStorageIsNotConfigured() {
    S3PhotoStorage storage = new S3PhotoStorage(new S3Properties("", "", "", "", ""), breakers);

    storage.ping();
  }
}
