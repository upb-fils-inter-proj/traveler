package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.serviceauth.ServiceClientProperties;
import ro.upb.traveler.admin.serviceauth.ServiceTokenInterceptor;
import ro.upb.traveler.admin.serviceauth.ServiceTokenProvider;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.voucher.VoucherRedemptionService;

/**
 * The client of the partner scan against a real HTTP server that is slow or silent: the call must
 * give up within 2 seconds (AC-33) and the partner gets a 502, not a hanging request.
 */
class TouristVoucherClientTimeoutTest {

  private static final String ANSWER =
      """
      {"voucherId":"4d3f1c2e-8f5a-4c1b-9a64-2f0f6a7b5e10",
       "rewardId":"9b2c7d3e-1f40-4a58-8c6d-3e5f7a9b1c20","rewardTitle":"Free coffee",
       "pointsSpent":150,"issuedAt":"2026-12-01T09:30:00Z","usedAt":"2026-12-05T14:02:11Z"}
      """;

  private HttpServer server;
  private volatile long delayMillis;
  private VouchersApi vouchers;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext(
        "/internal/v1/vouchers/redeem",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          try {
            Thread.sleep(delayMillis);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] body = ANSWER.getBytes(StandardCharsets.UTF_8);
          try {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          } catch (IOException gone) {
            // The client gave up: that is what the test wants.
          } finally {
            exchange.close();
          }
        });
    server.start();
    ServiceTokenInterceptor noToken =
        new ServiceTokenInterceptor(
            new ServiceTokenProvider(
                new ServiceClientProperties("", "", ""), RestClient.create(), Clock.systemUTC()));
    vouchers =
        new TouristBackendClientConfig()
            .touristVouchersApi(
                RestClient.builder(),
                "http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofMillis(400),
                Duration.ofMillis(1500),
                noToken,
                CircuitBreakerRegistry.ofDefaults());
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private RedeemRequest request() {
    return new RedeemRequest().qrToken("TRVV1.A.B").partnerId(UUID.randomUUID());
  }

  @Test
  void aFastAnswerIsRead() {
    delayMillis = 0;

    assertThat(vouchers.redeemVoucher(request(), "k").getRewardTitle()).isEqualTo("Free coffee");
  }

  @Test
  void aSlowTouristBackendIsGivenUpAfterTheReadTimeoutAndBefore2Seconds() {
    delayMillis = 4000;
    long start = System.nanoTime();

    assertThatThrownBy(() -> vouchers.redeemVoucher(request(), "k"))
        .isInstanceOf(ResourceAccessException.class);

    Duration took = Duration.ofNanos(System.nanoTime() - start);
    assertThat(took)
        .isGreaterThanOrEqualTo(Duration.ofMillis(1400))
        .isLessThan(Duration.ofSeconds(2));
  }

  @Test
  void thePartnerGets502WithinTwoSecondsWhenTheTouristBackendIsSlow() {
    delayMillis = 4000;
    InMemoryRewardStore store = new InMemoryRewardStore();
    UUID storeId = UUID.randomUUID();
    StaffUser owner = new StaffUser(UUID.randomUUID(), "a@example.ro", "partner", storeId);
    store.addPartner(storeId, "Cafe A");
    InMemoryAuditLog audit = new InMemoryAuditLog();
    VoucherRedemptionService service =
        new VoucherRedemptionService(store.partnerRepository, vouchers, audit, new ObjectMapper());
    long start = System.nanoTime();

    assertThatThrownBy(() -> service.redeem("TRVV1.A.B", "k", owner))
        .isInstanceOfSatisfying(
            ErrorResponseException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
              assertThat(e.getBody().getProperties())
                  .containsEntry("code", "TOURIST_BACKEND_UNAVAILABLE");
            });

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aTouristBackendThatIsNotListeningIsRefusedAtOnce() {
    server.stop(0);
    long start = System.nanoTime();

    assertThatThrownBy(() -> vouchers.redeemVoucher(request(), "k"))
        .isInstanceOf(ResourceAccessException.class);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
  }
}
