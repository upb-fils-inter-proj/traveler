package ro.upb.traveler.admin.resilience;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.admin.TouristBackendClientConfig;
import ro.upb.traveler.admin.serviceauth.ServiceTokenInterceptor;
import ro.upb.traveler.admin.serviceauth.ServiceTokenProvider;
import ro.upb.traveler.admin.touristclient.ApiClient;

/**
 * A tourist backend that is down, for the outage tests: the real client of the application (the
 * breaker of TouristBackendClientConfig) against a server that hangs or refuses.
 */
public final class TouristOutage implements AutoCloseable {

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

  private TouristOutage(HttpServer server) {
    this.server = server;
  }

  /** Accepts connections and never answers. */
  public static TouristOutage hanging() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      TouristOutage outage = new TouristOutage(server);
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
  public static TouristOutage refusing() {
    TouristOutage outage = hanging();
    outage.server.stop(0);
    return outage;
  }

  /** The client of the application, with short timeouts so that the test stays quick. */
  public ApiClient client() {
    ServiceTokenProvider tokens = mock(ServiceTokenProvider.class);
    when(tokens.token()).thenReturn("token");
    return new TouristBackendClientConfig()
        .touristBackendApiClient(
            RestClient.builder(),
            "http://127.0.0.1:" + server.getAddress().getPort(),
            Duration.ofMillis(500),
            Duration.ofSeconds(1),
            new ServiceTokenInterceptor(tokens),
            breakers);
  }

  public int requests() {
    return requests.get();
  }

  public boolean breakerIsOpen() {
    return breakers.circuitBreaker(Breakers.TOURIST_BACKEND).getState()
        == CircuitBreaker.State.OPEN;
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
