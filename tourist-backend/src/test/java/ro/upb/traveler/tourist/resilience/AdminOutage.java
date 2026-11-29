package ro.upb.traveler.tourist.resilience;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.AdminBackendClientConfig;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenInterceptor;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenProvider;

/**
 * An admin backend that is down, for the outage tests: the real client of the application (the
 * timeouts and the breaker of AdminBackendClientConfig) against a server that hangs or refuses.
 */
public final class AdminOutage implements AutoCloseable {

  private final HttpServer server;
  private final AtomicInteger requests = new AtomicInteger();
  public final CircuitBreakerRegistry breakers =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(10)
              .minimumNumberOfCalls(3)
              .failureRateThreshold(50)
              .waitDurationInOpenState(Duration.ofSeconds(30))
              .build());

  private AdminOutage(HttpServer server) {
    this.server = server;
  }

  /** Accepts connections and never answers (a hung process, a network that drops packets). */
  public static AdminOutage hanging() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      AdminOutage outage = new AdminOutage(server);
      server.setExecutor(Executors.newCachedThreadPool());
      server.createContext(
          "/",
          exchange -> {
            outage.requests.incrementAndGet();
            try {
              Thread.sleep(10_000);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            exchange.close();
          });
      server.start();
      return outage;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Nothing listens on the port any more. */
  public static AdminOutage refusing() {
    AdminOutage outage = hanging();
    outage.server.stop(0);
    return outage;
  }

  /** The client of the application, with its default timeouts and its breaker. */
  public InternalApi client() {
    ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
    when(tokens.token()).thenReturn("token");
    return new AdminBackendClientConfig()
        .adminBackendInternalApi(
            RestClient.builder(),
            "http://127.0.0.1:" + server.getAddress().getPort(),
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            new ServiceTokenInterceptor(tokens),
            breakers);
  }

  /** How many requests reached the server. */
  public int requests() {
    return requests.get();
  }

  public boolean breakerIsOpen() {
    return breakers.circuitBreaker(Breakers.ADMIN_BACKEND).getState()
        == io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
