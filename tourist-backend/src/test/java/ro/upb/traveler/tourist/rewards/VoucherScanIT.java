package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.InternalJwtDecoder;
import ro.upb.traveler.tourist.auth.ServiceTokens;

/**
 * POST /internal/v1/vouchers/redeem against PostgreSQL, called with a service token as the admin
 * backend does: the transaction that marks a voucher as used (AC-33), the refusals, the row lock
 * and the idempotency key.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class VoucherScanIT {

  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final KeyPair VOUCHER_KEYS = RewardFixtures.newKeyPair();
  private static final VoucherSigner SIGNER = new VoucherSigner(VOUCHER_KEYS.getPrivate());
  private static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();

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
    registry.add("traveler.scheduling.enabled", () -> "false");
    registry.add(
        "traveler.voucher.signing-key",
        () -> Base64.getEncoder().encodeToString(VOUCHER_KEYS.getPrivate().getEncoded()));
  }

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;

  private final UUID store = RewardFixtures.CENTRAL;
  private final UUID otherStore = RewardFixtures.OLD_TOWN;
  private UUID userId;

  @BeforeEach
  void setUp() {
    userId = UUID.randomUUID();
    jdbc.update(
        "insert into app_users (id, oidc_issuer, oidc_subject, status)"
            + " values (?, 'https://auth.test/', ?, 'active')",
        userId,
        "tourist-" + userId);
  }

  /** A voucher row of the tourist, and its token. */
  private String issue(UUID partnerId, Instant expiresAt, Instant usedAt) {
    UUID id = UUID.randomUUID();
    Instant seconds = expiresAt.truncatedTo(ChronoUnit.SECONDS);
    String token = SIGNER.token(id, partnerId, seconds);
    jdbc.update(
        """
        insert into vouchers (id, user_id, reward_id, partner_id, token_hash, points_spent,
                              issued_at, expires_at, used_at, reward_title, partner_name,
                              partner_address)
        values (?, ?, ?, ?, ?, 150, now() - interval '1 day', ?, ?, 'Free coffee', 'Cafe Central',
                'Strada 1')
        """,
        id,
        userId,
        UUID.randomUUID(),
        partnerId,
        VoucherSigner.hash(token),
        java.sql.Timestamp.from(seconds),
        usedAt == null ? null : java.sql.Timestamp.from(usedAt));
    return token;
  }

  private static UUID voucherId(String token) {
    return SIGNER.verify(token).orElseThrow().voucherId();
  }

  private ResultActions scan(String token, UUID partnerId, String key) throws Exception {
    var request =
        post("/internal/v1/vouchers/redeem")
            .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(JSON.writeValueAsString(Map.of("qrToken", token, "partnerId", partnerId)));
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return mvc.perform(request);
  }

  private Instant usedAt(UUID voucherId) {
    java.sql.Timestamp at =
        jdbc.queryForObject(
            "select used_at from vouchers where id = ?", java.sql.Timestamp.class, voucherId);
    return at == null ? null : at.toInstant();
  }

  private int outboxEvents() {
    return jdbc.queryForObject("select count(*) from outbox_events", Integer.class);
  }

  @Test
  void aValidScanMarksTheVoucherAsUsedWithin2Seconds() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    // Warm: the JIT and the connection pool are not what AC-33 measures.
    scan(token, otherStore, null);
    long start = System.nanoTime();

    ResultActions result = scan(token, store, null);
    Duration took = Duration.ofNanos(System.nanoTime() - start);

    result
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.voucherId").value(voucherId(token).toString()))
        .andExpect(jsonPath("$.rewardId").exists())
        .andExpect(jsonPath("$.rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.pointsSpent").value(150))
        .andExpect(jsonPath("$.issuedAt").exists())
        .andExpect(jsonPath("$.usedAt").exists());
    assertThat(took).isLessThan(Duration.ofSeconds(2));
    assertThat(usedAt(voucherId(token))).isNotNull();
    JsonNode body = JSON.readTree(result.andReturn().getResponse().getContentAsString());
    // No tourist identity in the answer.
    assertThat(body.size()).isEqualTo(6);
    assertThat(result.andReturn().getResponse().getContentAsString())
        .doesNotContain(userId.toString());
  }

  @Test
  void aSecondScanIsRefusedAsUsedAndKeepsTheFirstTime() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    scan(token, store, null).andExpect(status().isOk());
    Instant first = usedAt(voucherId(token));

    scan(token, store, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VOUCHER_USED"))
        .andExpect(jsonPath("$.usedAt").value(first.toString()));

    assertThat(usedAt(voucherId(token))).isEqualTo(first);
  }

  @Test
  void anExpiredVoucherIsRefusedAndStaysUnused() throws Exception {
    Instant expired = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
    String token = issue(store, expired, null);

    scan(token, store, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VOUCHER_EXPIRED"))
        .andExpect(jsonPath("$.expiresAt").value(expired.toString()));

    assertThat(usedAt(voucherId(token))).isNull();
  }

  @Test
  void aVoucherOfAnotherStoreIsRefusedAndStaysUnused() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);

    scan(token, otherStore, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));

    assertThat(usedAt(voucherId(token))).isNull();
    // The right store can still use it.
    scan(token, store, null).andExpect(status().isOk());
  }

  @Test
  void anUnknownTokenAndABadSignatureAreInvalid() throws Exception {
    String unknown = SIGNER.token(UUID.randomUUID(), store, Instant.now().plusSeconds(3600));
    String foreign =
        new VoucherSigner(RewardFixtures.newKeyPair().getPrivate())
            .token(UUID.randomUUID(), store, Instant.now().plusSeconds(3600));

    for (String token : List.of(unknown, foreign, "TRVV1.AAAA.BBBB", "nonsense")) {
      scan(token, store, null)
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("INVALID_VOUCHER"));
    }
  }

  @Test
  void aTokenThatIsOnlyKnownByItsHashIsStillChecked() throws Exception {
    // The row exists, but the token in the request is another signed token of the same voucher id.
    String real = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    String sameVoucherOtherExpiry =
        SIGNER.token(voucherId(real), store, Instant.now().plus(Duration.ofDays(9)));

    scan(sameVoucherOtherExpiry, store, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_VOUCHER"));

    assertThat(usedAt(voucherId(real))).isNull();
  }

  @Test
  void scanningDoesNotTouchThePointsOrTheOutbox() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    int events = outboxEvents();
    int ledger = jdbc.queryForObject("select count(*) from points_ledger", Integer.class);

    scan(token, store, null).andExpect(status().isOk());

    assertThat(outboxEvents()).isEqualTo(events);
    assertThat(jdbc.queryForObject("select count(*) from points_ledger", Integer.class))
        .isEqualTo(ledger);
  }

  @Test
  void twoScansAtTheSameTimeGiveExactlyOneSuccess() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> answers = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      answers.add(
          pool.submit(() -> {
            start.await();
            return scan(token, store, null).andReturn().getResponse().getStatus();
          }));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (Future<Integer> answer : answers) {
      statuses.add(answer.get());
    }
    pool.shutdown();

    assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
    assertThat(statuses.stream().filter(s -> s == 409)).hasSize(threads - 1);
    assertThat(usedAt(voucherId(token))).isNotNull();
  }

  @Test
  void theSameKeyAgainReturnsTheOriginalAnswer() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    String key = "scan-" + UUID.randomUUID();
    String first =
        scan(token, store, key)
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    Instant usedAt = usedAt(voucherId(token));

    String again =
        scan(token, store, key)
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(JSON.readTree(again)).isEqualTo(JSON.readTree(first));
    assertThat(usedAt(voucherId(token))).isEqualTo(usedAt);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from processed_requests where idempotency_key = ?",
                Integer.class,
                VoucherScanService.scoped(key)))
        .isEqualTo(1);
    // Another key is a new scan of a used voucher.
    scan(token, store, key + "-2")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VOUCHER_USED"));
  }

  @Test
  void theSameKeyAtTheSameTimeAnswers200Everywhere() throws Exception {
    String token = issue(store, Instant.now().plus(Duration.ofDays(5)), null);
    String key = "scan-" + UUID.randomUUID();
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> answers = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      answers.add(
          pool.submit(() -> {
            start.await();
            return scan(token, store, key).andReturn().getResponse().getStatus();
          }));
    }
    start.countDown();
    for (Future<Integer> answer : answers) {
      assertThat(answer.get()).isEqualTo(200);
    }
    pool.shutdown();
  }

  @Test
  void theScanNeedsAServiceToken() throws Exception {
    mvc.perform(
            post("/internal/v1/vouchers/redeem")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"qrToken\":\"t\",\"partnerId\":\"" + store + "\"}"))
        .andExpect(status().isUnauthorized());
  }
}
