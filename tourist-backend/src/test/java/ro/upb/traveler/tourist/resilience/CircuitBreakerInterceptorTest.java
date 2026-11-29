package ro.upb.traveler.tourist.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** The breaker of a client, with a fake server that fails on demand (no network). */
class CircuitBreakerInterceptorTest {

  /** What the fake server does with the next calls. */
  private enum Mode {
    WORKS,
    ERROR_500,
    NOT_FOUND,
    CONNECTION_REFUSED,
    SLOW
  }

  private volatile Mode mode = Mode.WORKS;
  private final AtomicInteger reachedTheServer = new AtomicInteger();

  private final ClientHttpRequestFactory fakeServer =
      (URI uri, HttpMethod method) ->
          new org.springframework.mock.http.client.MockClientHttpRequest(method, uri) {
            @Override
            protected org.springframework.http.client.ClientHttpResponse executeInternal()
                throws IOException {
              reachedTheServer.incrementAndGet();
              switch (mode) {
                case CONNECTION_REFUSED -> throw new IOException("Connection refused");
                case ERROR_500 -> {
                  return new MockClientHttpResponse(new byte[0], HttpStatus.INTERNAL_SERVER_ERROR);
                }
                case NOT_FOUND -> {
                  return new MockClientHttpResponse(new byte[0], HttpStatus.NOT_FOUND);
                }
                case SLOW -> {
                  try {
                    Thread.sleep(60);
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }
                  return new MockClientHttpResponse("ok".getBytes(), HttpStatus.OK);
                }
                default -> {
                  return new MockClientHttpResponse("ok".getBytes(), HttpStatus.OK);
                }
              }
            }
          };

  // Window of 4 calls, opens at 50 % failures from 4 calls, half-open after 150 ms on its own,
  // two trial calls, calls over 40 ms are slow (every one of them, so 100 % slow opens it).
  private final CircuitBreaker breaker =
      CircuitBreaker.of(
          "test",
          CircuitBreakerConfig.custom()
              .slidingWindowSize(4)
              .minimumNumberOfCalls(4)
              .failureRateThreshold(50)
              .slowCallDurationThreshold(Duration.ofMillis(40))
              .slowCallRateThreshold(100)
              .waitDurationInOpenState(Duration.ofMillis(150))
              .permittedNumberOfCallsInHalfOpenState(2)
              .automaticTransitionFromOpenToHalfOpenEnabled(true)
              .build());

  private final RestClient client =
      RestClient.builder()
          .requestFactory(fakeServer)
          .requestInterceptor(new CircuitBreakerInterceptor(breaker))
          .build();

  private String call() {
    return client.get().uri("http://admin.test/x").retrieve().body(String.class);
  }

  private void failFourTimes() {
    mode = Mode.CONNECTION_REFUSED;
    for (int i = 0; i < 4; i++) {
      assertThatThrownBy(this::call).isInstanceOf(ResourceAccessException.class);
    }
  }

  private static void waitUntil(Supplier<Boolean> condition) throws InterruptedException {
    long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    while (!condition.get() && System.nanoTime() < end) {
      Thread.sleep(10);
    }
  }

  @Test
  void callsGoThroughWhileTheBreakerIsClosed() {
    assertThat(call()).isEqualTo("ok");
    assertThat(breaker.getState()).isEqualTo(State.CLOSED);
  }

  @Test
  void opensAfterTheFailuresAndThenFailsFastWithoutReachingTheServer() {
    failFourTimes();

    assertThat(breaker.getState()).isEqualTo(State.OPEN);
    int before = reachedTheServer.get();
    long start = System.nanoTime();
    assertThatThrownBy(this::call).isInstanceOf(CallNotPermittedException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(100));
    assertThat(reachedTheServer.get()).isEqualTo(before);
  }

  @Test
  void answersWithStatus5xxCountAsFailures() {
    mode = Mode.ERROR_500;
    for (int i = 0; i < 4; i++) {
      assertThatThrownBy(this::call).isInstanceOf(HttpServerErrorException.class);
    }

    assertThat(breaker.getState()).isEqualTo(State.OPEN);
  }

  @Test
  void answersWithStatus4xxDoNotOpenTheBreaker() {
    mode = Mode.NOT_FOUND;
    for (int i = 0; i < 10; i++) {
      assertThatThrownBy(this::call).isInstanceOf(HttpClientErrorException.class);
    }

    assertThat(breaker.getState()).isEqualTo(State.CLOSED);
  }

  @Test
  void slowCallsOpenItToo() {
    mode = Mode.SLOW;
    for (int i = 0; i < 4; i++) {
      assertThat(call()).isEqualTo("ok");
    }

    assertThat(breaker.getState()).isEqualTo(State.OPEN);
  }

  @Test
  void becomesHalfOpenAfterTheWaitAndClosesAfterTwoGoodTrialCalls() throws Exception {
    failFourTimes();
    mode = Mode.WORKS;

    waitUntil(() -> breaker.getState() == State.HALF_OPEN);
    assertThat(breaker.getState()).isEqualTo(State.HALF_OPEN);

    assertThat(call()).isEqualTo("ok");
    assertThat(breaker.getState()).isEqualTo(State.HALF_OPEN);
    assertThat(call()).isEqualTo("ok");
    assertThat(breaker.getState()).isEqualTo(State.CLOSED);
  }

  @Test
  void aHalfOpenBreakerWhoseTrialCallsFailOpensAgain() throws Exception {
    failFourTimes();
    waitUntil(() -> breaker.getState() == State.HALF_OPEN);

    // The verdict comes when both trial calls are done: 2 of 2 failed.
    assertThatThrownBy(this::call).isInstanceOf(ResourceAccessException.class);
    assertThatThrownBy(this::call).isInstanceOf(ResourceAccessException.class);

    assertThat(breaker.getState()).isEqualTo(State.OPEN);
    assertThatThrownBy(this::call).isInstanceOf(CallNotPermittedException.class);
  }

  @Test
  void onlyTheTrialCallsAreLetThroughWhileHalfOpen() throws Exception {
    failFourTimes();
    waitUntil(() -> breaker.getState() == State.HALF_OPEN);
    mode = Mode.WORKS;
    int before = reachedTheServer.get();

    // The trial calls are acquired but not finished: the third call is refused.
    breaker.acquirePermission();
    breaker.acquirePermission();
    assertThatThrownBy(this::call).isInstanceOf(CallNotPermittedException.class);
    assertThat(reachedTheServer.get()).isEqualTo(before);
  }
}
