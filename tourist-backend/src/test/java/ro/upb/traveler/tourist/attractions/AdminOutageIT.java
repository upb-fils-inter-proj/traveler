package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.attractions.StubServer.Answer;
import ro.upb.traveler.tourist.auth.TestTokens;
import ro.upb.traveler.tourist.features.Dependency;
import ro.upb.traveler.tourist.features.HealthMonitor;
import ro.upb.traveler.tourist.resilience.Breakers;

/**
 * The admin backend goes down while the tourist backend runs with Redis and PostgreSQL and the real
 * circuit breaker: GET /attractions keeps serving the last copy within 2 seconds, the breaker opens
 * and stops the calls, the health monitor sees the admin backend down but switches no feature off,
 * and GET /features says everything is available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminOutageIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final StubServer ADMIN = new StubServer();
  private static final ObjectMapper JSON = new ObjectMapper();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("traveler.admin-backend.base-url", ADMIN::url);
    // Every request may ask the admin backend, so that the breaker sees every failure.
    registry.add("traveler.attractions.retry-backoff", () -> "0s");
  }

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  @AfterAll
  static void stopStubs() {
    ADMIN.close();
  }

  @Autowired private MockMvc mvc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private CircuitBreakerRegistry breakers;
  @Autowired private HealthMonitor monitor;

  private String bearer;

  @BeforeEach
  void setUp() throws Exception {
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
    breakers.circuitBreaker(Breakers.ADMIN_BACKEND).reset();
    ADMIN.resetRequests();
    String catalogue =
        JSON.writeValueAsString(
            Fixtures.changes(
                42,
                Fixtures.open(
                    UUID.randomUUID(),
                    Fixtures.PELES_LAT,
                    Fixtures.PELES_LON,
                    "Castelul Peleș",
                    "Peleș Castle")));
    ADMIN.answer(path ->
        path.startsWith("/internal/v1/attractions") ? Answer.json(catalogue) : Answer.status(404));
    bearer = "Bearer " + TOKENS.token("tourist-" + UUID.randomUUID());
    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer))
        .andExpect(status().isOk());
  }

  private void attractionsAreServed() throws Exception {
    long start = System.nanoTime();
    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions[0].name").value("Castelul Peleș"));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
  }

  @Test
  void theLastCopyIsServedWhileTheAdminBackendIsDownAndTheBreakerStopsTheCalls() throws Exception {
    attractionsAreServed();
    // The fresh copy lives 60 seconds; the last copy has no expiry.
    redis.delete(List.of(CatalogCache.freshKey(Language.RO), CatalogCache.freshKey(Language.EN)));
    ADMIN.answer(path -> Answer.status(500));

    for (int i = 0; i < 3; i++) {
      attractionsAreServed();
      redis.delete(CatalogCache.freshKey(Language.RO));
    }
    assertThat(breakers.circuitBreaker(Breakers.ADMIN_BACKEND).getState())
        .isEqualTo(CircuitBreaker.State.OPEN);

    int calls = ADMIN.requests();
    for (int i = 0; i < 5; i++) {
      attractionsAreServed();
    }
    // Open: the admin backend was not asked again.
    assertThat(ADMIN.requests()).isEqualTo(calls);
  }

  @Test
  void theMonitorSeesTheAdminBackendDownButSwitchesNoFeatureOff() throws Exception {
    ADMIN.answer(path -> Answer.status(500));

    assertThat(monitor.run()).contains(Dependency.ADMIN_BACKEND);

    mvc.perform(get("/features").header(HttpHeaders.AUTHORIZATION, bearer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.flags[?(@.enabled == false)]").isEmpty());
  }
}
