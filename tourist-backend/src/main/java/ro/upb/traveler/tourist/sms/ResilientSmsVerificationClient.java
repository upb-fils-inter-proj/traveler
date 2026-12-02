package ro.upb.traveler.tourist.sms;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.DisposableBean;

/**
 * Puts every call to the SMS provider behind a timeout and the {@code smsProvider} circuit breaker
 * (see {@code Breakers}). A call that fails, or takes longer than the timeout, counts as a failure
 * of the breaker. While the breaker is open the call is refused at once, without reaching the
 * provider. All three cases end as {@link SmsUnavailableException}. A wrong code is an answer of
 * the provider ({@link VerificationResult}), not a failure; neither is a {@link
 * SmsRejectedException} (invalid number, too many requests), which passes through uncounted.
 *
 * <p>The health monitor switches the {@code profile} feature off while the breaker is open (see
 * {@code Dependency}).
 */
public class ResilientSmsVerificationClient implements SmsVerificationClient, DisposableBean {

  private final SmsVerificationClient delegate;
  private final CircuitBreaker breaker;
  private final Duration timeout;
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  public ResilientSmsVerificationClient(
      SmsVerificationClient delegate, CircuitBreaker breaker, Duration timeout) {
    this.delegate = delegate;
    this.breaker = breaker;
    this.timeout = timeout;
  }

  @Override
  public void sendCode(String phoneE164) {
    call(() -> {
      delegate.sendCode(phoneE164);
      return null;
    });
  }

  @Override
  public VerificationResult checkCode(String phoneE164, String code) {
    return call(() -> delegate.checkCode(phoneE164, code));
  }

  private <T> T call(Callable<T> task) {
    try {
      Object outcome =
          breaker.executeCallable(() -> {
            try {
              return withTimeout(task);
            } catch (SmsRejectedException e) {
              // The provider answered: a refusal of the request is not a failure.
              return new Rejected(e);
            }
          });
      if (outcome instanceof Rejected rejected) {
        throw rejected.exception();
      }
      @SuppressWarnings("unchecked")
      T result = (T) outcome;
      return result;
    } catch (SmsRejectedException e) {
      throw e;
    } catch (CallNotPermittedException e) {
      throw new SmsUnavailableException("The SMS provider is not called: its breaker is open", e);
    } catch (Exception e) {
      throw new SmsUnavailableException("The SMS provider call failed: " + e, e);
    }
  }

  private record Rejected(SmsRejectedException exception) {}

  private <T> T withTimeout(Callable<T> task) throws Exception {
    Future<T> running = executor.submit(task);
    try {
      return running.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException e) {
      running.cancel(true);
      throw e;
    } catch (ExecutionException e) {
      if (e.getCause() instanceof Exception cause) {
        throw cause;
      }
      throw e;
    } catch (InterruptedException e) {
      running.cancel(true);
      throw e;
    }
  }

  @Override
  public void destroy() {
    executor.shutdownNow();
  }
}
