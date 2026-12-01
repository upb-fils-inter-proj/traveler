package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.resilience.Breakers;

class ResilientSmsVerificationClientTest {

  private static final String PHONE = "+40721234567";

  private final SmsVerificationClient provider = mock(SmsVerificationClient.class);
  private final CircuitBreaker breaker =
      CircuitBreaker.of(
          Breakers.SMS_PROVIDER,
          CircuitBreakerConfig.custom()
              .slidingWindowSize(3)
              .minimumNumberOfCalls(3)
              .permittedNumberOfCallsInHalfOpenState(2)
              .waitDurationInOpenState(Duration.ofMinutes(5))
              .build());
  private final ResilientSmsVerificationClient client =
      new ResilientSmsVerificationClient(provider, breaker, Duration.ofMillis(200));

  @AfterEach
  void stop() {
    client.destroy();
  }

  @Test
  void aWorkingProviderIsPassedThrough() {
    given(provider.checkCode(PHONE, "123456")).willReturn(VerificationResult.VALID);

    client.sendCode(PHONE);
    assertThat(client.checkCode(PHONE, "123456")).isEqualTo(VerificationResult.VALID);

    verify(provider).sendCode(PHONE);
    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
  }

  @Test
  void aWrongCodeIsAnAnswerNotAFailure() {
    given(provider.checkCode(PHONE, "000000")).willReturn(VerificationResult.INVALID);

    for (int i = 0; i < 5; i++) {
      assertThat(client.checkCode(PHONE, "000000")).isEqualTo(VerificationResult.INVALID);
    }

    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
  }

  @Test
  void aFailingProviderBecomesSmsUnavailableAndOpensTheBreakerAfterThreeCalls() {
    doThrow(new IllegalStateException("provider down")).when(provider).sendCode(any());

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> client.sendCode(PHONE))
          .isInstanceOf(SmsUnavailableException.class)
          .hasCauseInstanceOf(IllegalStateException.class);
    }

    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
  }

  @Test
  void anOpenBreakerRefusesAtOnceWithoutCallingTheProvider() {
    breaker.transitionToOpenState();

    assertThatThrownBy(() -> client.sendCode(PHONE))
        .isInstanceOf(SmsUnavailableException.class)
        .hasCauseInstanceOf(CallNotPermittedException.class);
    assertThatThrownBy(() -> client.checkCode(PHONE, "123456"))
        .isInstanceOf(SmsUnavailableException.class);

    verifyNoInteractions(provider);
  }

  @Test
  void aSlowProviderTimesOutIsInterruptedAndCountsAsAFailure() throws InterruptedException {
    CountDownLatch interrupted = new CountDownLatch(1);
    doAnswer(
            call -> {
              try {
                Thread.sleep(5_000);
              } catch (InterruptedException e) {
                interrupted.countDown();
              }
              return null;
            })
        .when(provider)
        .sendCode(any());

    long start = System.nanoTime();
    assertThatThrownBy(() -> client.sendCode(PHONE))
        .isInstanceOf(SmsUnavailableException.class)
        .hasCauseInstanceOf(TimeoutException.class);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void theBreakerClosesAgainAfterGoodTrialCalls() {
    breaker.transitionToOpenState();
    breaker.transitionToHalfOpenState();

    client.sendCode(PHONE);
    client.sendCode(PHONE);

    assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
  }
}
