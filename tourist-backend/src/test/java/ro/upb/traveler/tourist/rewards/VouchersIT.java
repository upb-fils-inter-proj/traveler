package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.adminclient.model.InternalReward.StatusEnum;
import ro.upb.traveler.tourist.auth.TestTokens;
import ro.upb.traveler.tourist.rewards.FakeAdminBackend.Answer;

/**
 * GET /rewards, POST /vouchers and GET /me/vouchers against PostgreSQL and Redis, with a fake admin
 * backend for the rewards and a generated voucher signing key.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class VouchersIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final FakeAdminBackend ADMIN = new FakeAdminBackend();
  private static final KeyPair VOUCHER_KEYS = RewardFixtures.newKeyPair();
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
    registry.add("traveler.admin-backend.base-url", ADMIN::url);
    // The tests make the admin backend fail on purpose; the circuit breaker has its own tests.
    registry.add(
        "resilience4j.circuitbreaker.instances.adminBackend.minimumNumberOfCalls", () -> "100000");
    registry.add("traveler.rewards.retry-backoff", () -> "0s");
    // The outbox rows are read by the tests, so the sender must not take them.
    registry.add("traveler.scheduling.enabled", () -> "false");
    registry.add(
        "traveler.voucher.signing-key",
        () -> Base64.getEncoder().encodeToString(VOUCHER_KEYS.getPrivate().getEncoded()));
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
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;

  private final UUID coffee = UUID.randomUUID();
  private final UUID trip = UUID.randomUUID();
  private final UUID closed = UUID.randomUUID();
  private final UUID twoStores = UUID.randomUUID();
  private final UUID noStore = UUID.randomUUID();

  private String subject;
  private UUID userId;

  @BeforeEach
  void setUp() throws Exception {
    serveRewards();
    newTourist("Ana", 200);
  }

  /** Signs a new tourist in (the next requests are theirs), activates them and gives a profile. */
  private void newTourist(String firstName, int points) throws Exception {
    subject = "tourist-" + UUID.randomUUID();
    userId =
        UUID.fromString(
            JSON.readTree(
                    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .get("userId")
                .asText());
    jdbc.update("update app_users set status = 'active' where id = ?", userId);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at, points_balance)
        values (?, ?, 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now(), ?)
        """,
        userId,
        firstName,
        points);
    // The status is cached for 60 seconds.
    redis.delete(redis.keys("user-*"));
  }

  /** The fake admin backend answers with these rewards; the cache is emptied. */
  private void serveRewards() throws Exception {
    redis.delete(List.of(RewardCache.FRESH_KEY, RewardCache.LAST_KEY));
    String body =
        JSON.writeValueAsString(
            RewardFixtures.changes(
                11,
                RewardFixtures.adminReward(
                    coffee,
                    StatusEnum.ACTIVE,
                    "Free coffee",
                    150,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Cafe Central")),
                RewardFixtures.adminReward(
                    trip,
                    StatusEnum.ACTIVE,
                    "City trip",
                    900,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Cafe Central")),
                RewardFixtures.adminReward(
                    closed,
                    StatusEnum.DEACTIVATED,
                    "Old offer",
                    10,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Cafe Central")),
                RewardFixtures.adminReward(
                    twoStores,
                    StatusEnum.ACTIVE,
                    "Two stores",
                    20,
                    RewardFixtures.adminStore(RewardFixtures.OLD_TOWN, "Old Town Bakery"),
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Cafe Central")),
                RewardFixtures.adminReward(noStore, StatusEnum.ACTIVE, "No store", 5)));
    ADMIN.answer(
        path -> path.startsWith("/internal/v1/rewards") ? Answer.json(body) : Answer.status(404));
  }

  private String bearer() {
    return "Bearer " + TOKENS.token(subject);
  }

  private void setBalance(int points) {
    jdbc.update("update user_profiles set points_balance = ? where user_id = ?", points, userId);
  }

  private int balance() {
    return jdbc.queryForObject(
        "select points_balance from user_profiles where user_id = ?", Integer.class, userId);
  }

  private ResultActions redeem(UUID rewardId, UUID partnerId, String key) throws Exception {
    Map<String, Object> body = new java.util.HashMap<>();
    body.put("rewardId", rewardId);
    if (partnerId != null) {
      body.put("partnerId", partnerId);
    }
    var request =
        post("/vouchers")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(JSON.writeValueAsString(body));
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return mvc.perform(request);
  }

  private int count(String table) {
    return jdbc.queryForObject(
        "select count(*) from " + table + " where user_id = ?", Integer.class, userId);
  }

  private void assertNothingWritten(int balance) {
    assertThat(balance()).isEqualTo(balance);
    assertThat(count("vouchers")).isZero();
    assertThat(count("points_ledger")).isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_events where type = 'redemption'"
                    + " and payload ->> 'rewardId' in (?, ?)",
                Integer.class,
                coffee.toString(),
                trip.toString()))
        .isZero();
  }

  private static JsonNode body(ResultActions result) throws Exception {
    return JSON.readTree(result.andReturn().getResponse().getContentAsString());
  }

  // ---- GET /rewards ----

  @Test
  void theListShowsTheBalanceAndWhatIsAffordable() throws Exception {
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pointsBalance").value(200))
        .andExpect(jsonPath("$.rewards.length()").value(3))
        // cheapest first
        .andExpect(jsonPath("$.rewards[0].title").value("Two stores"))
        .andExpect(jsonPath("$.rewards[0].affordable").value(true))
        .andExpect(jsonPath("$.rewards[0].missingPoints").value(0))
        .andExpect(jsonPath("$.rewards[1].title").value("Free coffee"))
        .andExpect(jsonPath("$.rewards[1].pointCost").value(150))
        .andExpect(jsonPath("$.rewards[1].voucherValidDays").value(30))
        .andExpect(jsonPath("$.rewards[1].affordable").value(true))
        .andExpect(jsonPath("$.rewards[1].locations[0].name").value("Cafe Central"))
        .andExpect(jsonPath("$.rewards[1].locations[0].address").exists())
        .andExpect(jsonPath("$.rewards[1].locations[0].location.lat").value(45.64))
        .andExpect(jsonPath("$.rewards[2].title").value("City trip"))
        .andExpect(jsonPath("$.rewards[2].affordable").value(false))
        .andExpect(jsonPath("$.rewards[2].missingPoints").value(700));
  }

  @Test
  void aDeactivatedRewardAndARewardWithoutStoreAreNotShown() throws Exception {
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.rewards[?(@.title == 'Old offer')]").isEmpty())
        .andExpect(jsonPath("$.rewards[?(@.title == 'No store')]").isEmpty());
  }

  @Test
  void theListNeedsASignedInTourist() throws Exception {
    mvc.perform(get("/rewards")).andExpect(status().isUnauthorized());
    mvc.perform(get("/me/vouchers")).andExpect(status().isUnauthorized());
    mvc.perform(post("/vouchers").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theListComesFromTheCacheAndFallsBackToTheLastCopy() throws Exception {
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk());
    assertThat(redis.hasKey(RewardCache.FRESH_KEY)).isTrue();
    assertThat(redis.getExpire(RewardCache.FRESH_KEY)).isBetween(1L, 60L);
    ADMIN.resetRequests();
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk());
    assertThat(ADMIN.requests()).isZero();

    // The fresh copy expires and the admin backend is down: the last copy is served.
    redis.delete(RewardCache.FRESH_KEY);
    ADMIN.answer(path -> Answer.status(500));
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards.length()").value(3));

    redis.delete(RewardCache.LAST_KEY);
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isServiceUnavailable());
  }

  // ---- POST /vouchers ----

  @Test
  void aRedemptionDeductsThePointsAndMakesTheVoucherAndTheOutboxEvent() throws Exception {
    // Warm: sign-in, the rewards cache and the JIT are not what AC-32 measures.
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()));
    long start = System.nanoTime();
    ResultActions result = redeem(coffee, null, null);
    Duration took = Duration.ofNanos(System.nanoTime() - start);

    result
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.status").value("issued"))
        .andExpect(jsonPath("$.store.partnerId").value(RewardFixtures.CENTRAL.toString()))
        .andExpect(jsonPath("$.store.name").value("Cafe Central"))
        .andExpect(jsonPath("$.pointsSpent").value(150))
        .andExpect(jsonPath("$.pointsBalance").value(50))
        .andExpect(jsonPath("$.expiresAt").exists())
        .andExpect(jsonPath("$.qrToken").exists());
    // AC: the voucher is shown within 2 seconds.
    assertThat(took).isLessThan(Duration.ofSeconds(2));

    JsonNode voucher = body(result);
    assertThat(balance()).isEqualTo(50);

    Map<String, Object> row =
        jdbc.queryForMap(
            "select * from vouchers where id = ?", UUID.fromString(voucher.get("id").asText()));
    assertThat(row.get("user_id")).isEqualTo(userId);
    assertThat(row.get("reward_id")).isEqualTo(coffee);
    assertThat(row.get("partner_id")).isEqualTo(RewardFixtures.CENTRAL);
    assertThat(row.get("points_spent")).isEqualTo(150);
    assertThat(row.get("used_at")).isNull();
    assertThat(row.get("reward_title")).isEqualTo("Free coffee");
    assertThat(row.get("partner_name")).isEqualTo("Cafe Central");
    assertThat(
            jdbc.queryForObject(
                "select expires_at = issued_at + interval '720 hours' from vouchers where id = ?",
                Boolean.class,
                UUID.fromString(voucher.get("id").asText())))
        .isTrue();

    // Only the hash of the token is stored, and the token the app got is signed by us.
    String token = voucher.get("qrToken").asText();
    assertThat((byte[]) row.get("token_hash")).isEqualTo(VoucherSigner.hash(token));
    assertThat(signatureIsValid(token)).isTrue();

    List<Map<String, Object>> ledger =
        jdbc.queryForList("select * from points_ledger where user_id = ?", userId);
    assertThat(ledger).hasSize(1);
    assertThat(ledger.get(0).get("delta")).isEqualTo(-150);
    assertThat(ledger.get(0).get("reason")).isEqualTo("redemption");
    assertThat(ledger.get(0).get("voucher_id"))
        .isEqualTo(UUID.fromString(voucher.get("id").asText()));

    List<String> events =
        jdbc.queryForList(
            "select payload::text from outbox_events where type = 'redemption'"
                + " and payload ->> 'rewardId' = ?",
            String.class,
            coffee.toString());
    assertThat(events).hasSize(1);
    JsonNode payload = JSON.readTree(events.get(0));
    assertThat(payload.get("rewardId").asText()).isEqualTo(coffee.toString());
    assertThat(payload.get("partnerId").asText()).isEqualTo(RewardFixtures.CENTRAL.toString());
    assertThat(payload.get("points").asInt()).isEqualTo(150);
    assertThat(payload.size()).isEqualTo(3);
    // Anonymous: neither the user nor the voucher is in the event.
    assertThat(events.get(0))
        .doesNotContain(userId.toString())
        .doesNotContain(voucher.get("id").asText())
        .doesNotContain(subject);
  }

  @Test
  void notEnoughPointsAnswer409WithTheMissingPointsAndWriteNothing() throws Exception {
    setBalance(100);

    redeem(coffee, null, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ENOUGH_POINTS"))
        .andExpect(jsonPath("$.missingPoints").value(50))
        .andExpect(jsonPath("$.pointCost").value(150))
        .andExpect(jsonPath("$.pointsBalance").value(100));

    assertNothingWritten(100);
  }

  @Test
  void aDeactivatedRewardCannotBeRedeemed() throws Exception {
    redeem(closed, null, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_UNAVAILABLE"));
    redeem(noStore, null, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_UNAVAILABLE"));
    redeem(UUID.randomUUID(), null, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_UNAVAILABLE"));

    assertNothingWritten(200);
  }

  @Test
  void aRewardDeactivatedAfterItWasListedIsRefusedOnceTheCacheRefreshes() throws Exception {
    mvc.perform(get("/rewards").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.rewards.length()").value(3));

    // The admin deactivates the coffee; the fresh copy of 60 s ends.
    String body =
        JSON.writeValueAsString(
            RewardFixtures.changes(
                12,
                RewardFixtures.adminReward(
                    coffee,
                    StatusEnum.DEACTIVATED,
                    "Free coffee",
                    150,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Cafe Central"))));
    ADMIN.answer(path -> Answer.json(body));
    redis.delete(RewardCache.FRESH_KEY);

    redeem(coffee, null, null).andExpect(status().isConflict());
    assertNothingWritten(200);
  }

  @Test
  void aRewardAtSeveralStoresNeedsTheChoiceOfOne() throws Exception {
    redeem(twoStores, null, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("PARTNER_REQUIRED"));
    redeem(twoStores, UUID.randomUUID(), null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_UNAVAILABLE"));
    assertNothingWritten(200);

    redeem(twoStores, RewardFixtures.OLD_TOWN, null)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.store.name").value("Old Town Bakery"));
    assertThat(balance()).isEqualTo(180);
  }

  @Test
  void aBodyWithoutRewardIdIsABadRequest() throws Exception {
    mvc.perform(
            post("/vouchers")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest());
    assertNothingWritten(200);
  }

  @Test
  void aTouristWithoutProfileIsRefused() throws Exception {
    jdbc.update("delete from user_profiles where user_id = ?", userId);

    redeem(coffee, null, null)
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("PROFILE_INCOMPLETE"));
  }

  @Test
  void parallelRedemptionsNeverSpendMoreThanTheBalance() throws Exception {
    setBalance(250);
    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(() -> {
            go.await();
            // 8 x 150 points against a balance of 250: only one can win.
            return redeem(coffee, null, null).andReturn().getResponse().getStatus();
          }));
    }
    go.countDown();
    int created = 0;
    int refused = 0;
    for (Future<Integer> result : results) {
      int code = result.get();
      if (code == 201) {
        created++;
      } else if (code == 409) {
        refused++;
      }
    }
    pool.shutdown();

    assertThat(created).isEqualTo(1);
    assertThat(refused).isEqualTo(threads - 1);
    assertThat(balance()).isEqualTo(100);
    assertThat(count("vouchers")).isEqualTo(1);
    assertThat(count("points_ledger")).isEqualTo(1);
  }

  @Test
  void parallelRedemptionsThatFitAreAllServedAndTheLedgerAddsUp() throws Exception {
    setBalance(450);
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(() -> {
            go.await();
            return redeem(coffee, null, null).andReturn().getResponse().getStatus();
          }));
    }
    go.countDown();
    long created = 0;
    for (Future<Integer> result : results) {
      created += result.get() == 201 ? 1 : 0;
    }
    pool.shutdown();

    assertThat(created).isEqualTo(3);
    assertThat(balance()).isZero();
    assertThat(
            jdbc.queryForObject(
                "select sum(delta) from points_ledger where user_id = ?", Integer.class, userId))
        .isEqualTo(-450);
  }

  // ---- Idempotency ----

  @Test
  void aRetryWithTheSameKeyReturnsTheSameVoucherAndDeductsOnce() throws Exception {
    ResultActions first = redeem(coffee, null, "retry-1");
    first.andExpect(status().isCreated()).andExpect(header().doesNotExist("Idempotent-Replayed"));

    ResultActions second = redeem(coffee, null, "retry-1");
    second
        .andExpect(status().isCreated())
        .andExpect(header().string("Idempotent-Replayed", "true"));

    assertThat(body(second).get("id").asText()).isEqualTo(body(first).get("id").asText());
    assertThat(body(second).get("qrToken").asText()).isEqualTo(body(first).get("qrToken").asText());
    assertThat(balance()).isEqualTo(50);
    assertThat(count("vouchers")).isEqualTo(1);
    assertThat(count("points_ledger")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_events where type = 'redemption'"
                    + " and payload ->> 'rewardId' = ?",
                Integer.class,
                coffee.toString()))
        .isEqualTo(1);
  }

  @Test
  void aRetryStillWorksWhenThePointsAreGoneAndTheRewardIsDeactivated() throws Exception {
    setBalance(150);
    JsonNode first = body(redeem(coffee, null, "retry-2").andExpect(status().isCreated()));
    assertThat(balance()).isZero();
    ADMIN.answer(path -> Answer.status(500));
    redis.delete(List.of(RewardCache.FRESH_KEY, RewardCache.LAST_KEY));

    JsonNode retry = body(redeem(coffee, null, "retry-2").andExpect(status().isCreated()));

    assertThat(retry.get("id").asText()).isEqualTo(first.get("id").asText());
    assertThat(retry.get("pointsBalance").asInt()).isZero();
    assertThat(count("vouchers")).isEqualTo(1);
  }

  @Test
  void parallelRetriesWithTheSameKeyMakeOneVoucher() throws Exception {
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch go = new CountDownLatch(1);
    List<Future<MvcResult>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(() -> {
            go.await();
            return redeem(coffee, null, "same-key").andReturn();
          }));
    }
    go.countDown();
    java.util.Set<String> ids = new java.util.HashSet<>();
    for (Future<MvcResult> result : results) {
      MvcResult done = result.get();
      assertThat(done.getResponse().getStatus()).isEqualTo(201);
      ids.add(JSON.readTree(done.getResponse().getContentAsString()).get("id").asText());
    }
    pool.shutdown();

    assertThat(ids).hasSize(1);
    assertThat(balance()).isEqualTo(50);
    assertThat(count("vouchers")).isEqualTo(1);
  }

  @Test
  void theSameKeyForAnotherRewardIsRefused() throws Exception {
    redeem(coffee, null, "mixed").andExpect(status().isCreated());

    redeem(twoStores, RewardFixtures.CENTRAL, "mixed")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

    assertThat(balance()).isEqualTo(50);
    assertThat(count("vouchers")).isEqualTo(1);
  }

  @Test
  void aKeyOfAnotherTouristIsNotARetry() throws Exception {
    redeem(coffee, null, "shared-key").andExpect(status().isCreated());

    newTourist("Ion", 200);

    redeem(coffee, null, "shared-key")
        .andExpect(status().isCreated())
        .andExpect(header().doesNotExist("Idempotent-Replayed"));
    assertThat(balance()).isEqualTo(50);
    assertThat(count("vouchers")).isEqualTo(1);
  }

  // ---- GET /me/vouchers ----

  @Test
  void theVoucherListHasNewestFirstAndTheStatusFollowsTheDates() throws Exception {
    setBalance(1000);
    JsonNode a = body(redeem(coffee, null, null).andExpect(status().isCreated()));
    JsonNode b = body(redeem(coffee, null, null).andExpect(status().isCreated()));
    JsonNode c = body(redeem(coffee, null, null).andExpect(status().isCreated()));
    // Order by issue time, then one voucher used and one expired by its date.
    jdbc.update(
        "update vouchers set issued_at = now() - interval '3 hours' where id = ?",
        UUID.fromString(a.get("id").asText()));
    jdbc.update(
        "update vouchers set issued_at = now() - interval '2 hours', used_at = now() where id = ?",
        UUID.fromString(b.get("id").asText()));
    jdbc.update(
        "update vouchers set issued_at = now() - interval '1 hour',"
            + " expires_at = now() - interval '1 minute' where id = ?",
        UUID.fromString(c.get("id").asText()));

    ResultActions list =
        mvc.perform(get("/me/vouchers").header(HttpHeaders.AUTHORIZATION, bearer()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].id").value(c.get("id").asText()))
            .andExpect(jsonPath("$[0].status").value("expired"))
            .andExpect(jsonPath("$[0].qrToken").doesNotExist())
            .andExpect(jsonPath("$[1].id").value(b.get("id").asText()))
            .andExpect(jsonPath("$[1].status").value("used"))
            .andExpect(jsonPath("$[1].usedAt").exists())
            .andExpect(jsonPath("$[1].qrToken").doesNotExist())
            .andExpect(jsonPath("$[2].id").value(a.get("id").asText()))
            .andExpect(jsonPath("$[2].status").value("issued"))
            .andExpect(jsonPath("$[2].rewardTitle").value("Free coffee"))
            .andExpect(jsonPath("$[2].store.name").value("Cafe Central"));
    // The token of an issued voucher is the one the redemption returned.
    assertThat(body(list).get(2).get("qrToken").asText()).isEqualTo(a.get("qrToken").asText());
  }

  @Test
  void aVoucherStaysInTheListAfterItsRewardIsDeactivated() throws Exception {
    redeem(coffee, null, null).andExpect(status().isCreated());
    String body =
        JSON.writeValueAsString(
            RewardFixtures.changes(
                12,
                RewardFixtures.adminReward(coffee, StatusEnum.DEACTIVATED, "Free coffee", 150)));
    ADMIN.answer(path -> Answer.json(body));
    redis.delete(RewardCache.FRESH_KEY);

    mvc.perform(get("/me/vouchers").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].status").value("issued"))
        .andExpect(jsonPath("$[0].rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$[0].store.name").value("Cafe Central"))
        .andExpect(jsonPath("$[0].qrToken").exists());
  }

  @Test
  void aTouristSeesOnlyTheirOwnVouchers() throws Exception {
    redeem(coffee, null, null).andExpect(status().isCreated());

    newTourist("Ion", 200);

    mvc.perform(get("/me/vouchers").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(0));
  }

  private static boolean signatureIsValid(String token) throws Exception {
    int dot = token.lastIndexOf('.');
    Signature verifier = Signature.getInstance("Ed25519");
    verifier.initVerify(VOUCHER_KEYS.getPublic());
    verifier.update(token.substring(0, dot).getBytes(StandardCharsets.US_ASCII));
    return verifier.verify(Base64.getUrlDecoder().decode(token.substring(dot + 1)));
  }
}
