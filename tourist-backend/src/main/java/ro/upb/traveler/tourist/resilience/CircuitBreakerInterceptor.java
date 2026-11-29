package ro.upb.traveler.tourist.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Puts every call of a {@code RestClient} behind a circuit breaker. A connection error, a timeout
 * and an answer with status 5xx count as failures; so do calls slower than the breaker's {@code
 * slowCallDurationThreshold}. Answers with status 4xx do not: the other side works, the request was
 * refused.
 *
 * <p>While the breaker is open the call fails at once with a {@link CallNotPermittedException},
 * without a connection. Add this interceptor first, so that it wraps the interceptors that add the
 * service token (a token that cannot be fetched is a failed call too).
 */
public class CircuitBreakerInterceptor implements ClientHttpRequestInterceptor {

  private final CircuitBreaker breaker;

  public CircuitBreakerInterceptor(CircuitBreaker breaker) {
    this.breaker = breaker;
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    breaker.acquirePermission();
    long start = System.nanoTime();
    ClientHttpResponse response;
    int status;
    try {
      response = execution.execute(request, body);
      status = response.getStatusCode().value();
    } catch (IOException | RuntimeException e) {
      breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
      throw e;
    }
    long duration = System.nanoTime() - start;
    if (status >= 500) {
      breaker.onError(
          duration, TimeUnit.NANOSECONDS, new IOException("The server answered " + status));
    } else {
      breaker.onSuccess(duration, TimeUnit.NANOSECONDS);
    }
    return response;
  }
}
