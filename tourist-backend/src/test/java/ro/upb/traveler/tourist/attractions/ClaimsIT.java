package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.security.KeyPair;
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
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction.StatusEnum;
import ro.upb.traveler.tourist.attractions.StubServer.Answer;
import ro.upb.traveler.tourist.auth.TestTokens;

/** POST /claims against PostGIS and Redis, with a fake admin backend and a generated QR key. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ClaimsIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final StubServer ADMIN = new StubServer();
  private static final KeyPair QR_KEYS = QrTokens.newKeyPair();
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * One degree of latitude is 111.195 km on the sphere PostGIS uses, so these are about 40 and 60
   * m.
   */
  private static final double M40 = 0.00036;

  private static final double M60 = 0.00054;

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
    registry.add("traveler.attractions.retry-backoff", () -> "0s");
    registry.add(
        "traveler.qr.public-key",
        () -> Base64.getEncoder().encodeToString(QR_KEYS.getPublic().getEncoded()));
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

  private final UUID peles = UUID.randomUUID();
  private final UUID closedOne = UUID.randomUUID();
  private final UUID dangerous = UUID.randomUUID();
  private final UUID reprinted = UUID.randomUUID();

  private String subject;
  private UUID userId;

  @BeforeEach
  void setUp() throws Exception {
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
    String catalogue = catalogue();
    ADMIN.answer(path ->
        path.startsWith("/internal/v1/attractions") ? Answer.json(catalogue) : Answer.status(404));
    subject = "tourist-" + UUID.randomUUID();
    userId =
        UUID.fromString(
            JsonPath.read(
                mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(),
                "$.userId"));
    makeActive();
  }

  private void makeActive() {
    jdbc.update("update app_users set status = 'active' where id = ?", userId);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at)
        values (?, 'Ana', 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now())
        """,
        userId);
    // The status is cached for 60 seconds.
    redis.delete(redis.keys("user-*"));
  }

  private String catalogue() throws Exception {
    InternalAttraction danger =
        Fixtures.attraction(dangerous, StatusEnum.OPEN, 45.37, 25.55, "Pericol", "Danger", null);
    danger.setDangerFlag(true);
    InternalAttraction second =
        Fixtures.attraction(
            reprinted, StatusEnum.OPEN, 45.38, 25.56, "Retipărit", "Reprinted", null);
    second.setQrVersion(2);
    return JSON.writeValueAsString(
        Fixtures.changes(
            7,
            Fixtures.open(peles, Fixtures.PELES_LAT, Fixtures.PELES_LON, "Peleș", "Peles"),
            Fixtures.attraction(
                closedOne, StatusEnum.CLOSED, 45.39, 25.57, "Închis", "Closed", null),
            danger,
            second));
  }

  private String bearer() {
    return "Bearer " + TOKENS.token(subject);
  }

  private String token(UUID attraction, int version) {
    return QrTokens.sign(QR_KEYS.getPrivate(), attraction, version);
  }

  private ResultActions claim(String qrToken, double lat, double lon, double accuracy)
      throws Exception {
    String body =
        JSON.writeValueAsString(
            Map.of("qrToken", qrToken, "lat", lat, "lon", lon, "accuracyM", accuracy));
    return mvc.perform(
        post("/claims")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions claimAtPeles(double latOffset, double accuracy) throws Exception {
    return claim(token(peles, 1), Fixtures.PELES_LAT + latOffset, Fixtures.PELES_LON, accuracy);
  }

  private void assertRefused(ResultActions result, int status, String code) throws Exception {
    result
        .andExpect(status().is(status))
        .andExpect(jsonPath("$.code").value(code))
        .andExpect(jsonPath("$.detail").exists());
    assertNothingWritten();
  }

  private void assertNothingWritten() {
    assertThat(count("progress")).isZero();
    assertThat(count("points_ledger")).isZero();
    assertThat(balance()).isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_events where type = 'claim' and payload->>'attractionId' = ?",
                Integer.class,
                peles.toString()))
        .isZero();
  }

  private int count(String table) {
    return jdbc.queryForObject(
        "select count(*) from " + table + " where user_id = ?", Integer.class, userId);
  }

  private int balance() {
    return jdbc.queryForObject(
        "select points_balance from user_profiles where user_id = ?", Integer.class, userId);
  }

  @Test
  void aClaimWritesProgressLedgerBalanceAndAnAnonymousOutboxEvent() throws Exception {
    MvcResult result =
        claimAtPeles(M40, 8)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.attractionId").value(peles.toString()))
            .andExpect(jsonPath("$.pointsAwarded").value(10))
            .andExpect(jsonPath("$.pointsBalance").value(10))
            .andExpect(jsonPath("$.claimedAt").exists())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).doesNotContain(userId.toString());

    Map<String, Object> progress =
        jdbc.queryForMap("select * from progress where user_id = ?", userId);
    assertThat(progress.get("attraction_id")).isEqualTo(peles);
    assertThat(progress.get("points_awarded")).isEqualTo(10);
    assertThat(progress.get("source")).isEqualTo("scan");
    assertThat(((Number) progress.get("distance_m")).doubleValue()).isBetween(35.0, 45.0);
    assertThat(progress.get("route_id")).isNull();

    Map<String, Object> ledger =
        jdbc.queryForMap("select * from points_ledger where user_id = ?", userId);
    assertThat(ledger.get("delta")).isEqualTo(10);
    assertThat(ledger.get("reason")).isEqualTo("claim");
    assertThat(ledger.get("attraction_id")).isEqualTo(peles);
    assertThat(balance()).isEqualTo(10);

    Map<String, Object> outbox =
        jdbc.queryForMap(
            "select event_id, type, payload::text as payload, sent_at from outbox_events"
                + " where payload->>'attractionId' = ?",
            peles.toString());
    assertThat(outbox.get("type")).isEqualTo("claim");
    assertThat(outbox.get("event_id")).isNotNull();
    assertThat(outbox.get("sent_at")).isNull();
    String payload = (String) outbox.get("payload");
    assertThat(JsonPath.<Integer>read(payload, "$.points")).isEqualTo(10);
    assertThat(JsonPath.<String>read(payload, "$.claimedAt")).isNotBlank();
    assertThat(JsonPath.<Map<String, Object>>read(payload, "$").keySet())
        .containsExactlyInAnyOrder("attractionId", "points", "claimedAt");
    assertThat(payload).doesNotContain(userId.toString()).doesNotContain(subject);
  }

  @Test
  void aSecondScanIsAlreadyClaimed() throws Exception {
    claimAtPeles(0, 5).andExpect(status().isCreated());
    claimAtPeles(0, 5)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_CLAIMED"));
    assertThat(count("progress")).isEqualTo(1);
    assertThat(count("points_ledger")).isEqualTo(1);
    assertThat(balance()).isEqualTo(10);
  }

  @Test
  void anOldQrVersionIsInvalid() throws Exception {
    // The catalogue is at version 2 of this attraction, the printed code says 1.
    assertRefused(claim(token(reprinted, 1), 45.38, 25.56, 5), 409, "INVALID_CODE");
    claim(token(reprinted, 2), 45.38, 25.56, 5).andExpect(status().isCreated());
  }

  @Test
  void aForgedOrUnknownCodeIsInvalid() throws Exception {
    String forged = QrTokens.sign(QrTokens.newKeyPair().getPrivate(), peles, 1);
    assertRefused(claim(forged, Fixtures.PELES_LAT, Fixtures.PELES_LON, 5), 409, "INVALID_CODE");
    assertRefused(claim("garbage", Fixtures.PELES_LAT, Fixtures.PELES_LON, 5), 409, "INVALID_CODE");
    assertRefused(
        claim(token(UUID.randomUUID(), 1), Fixtures.PELES_LAT, Fixtures.PELES_LON, 5),
        409,
        "INVALID_CODE");
  }

  @Test
  void sixtyMetersAwayIsTooFarAndFortyMetersAwaySucceeds() throws Exception {
    assertRefused(claimAtPeles(M60, 5), 409, "TOO_FAR");
    assertRefused(claimAtPeles(-M60, 5), 409, "TOO_FAR");
    claimAtPeles(M40, 5).andExpect(status().isCreated());
  }

  @Test
  void aWeakFixIsRefusedEvenWhenCloseEnough() throws Exception {
    assertRefused(claimAtPeles(0, 80), 409, "WEAK_GPS");
    claimAtPeles(0, 50).andExpect(status().isCreated());
  }

  @Test
  void aClosedAttractionCannotBeClaimed() throws Exception {
    claim(token(closedOne, 1), 45.39, 25.57, 5)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CLOSED"));
    assertThat(count("progress")).isZero();
  }

  @Test
  void aDangerousAttractionCannotBeClaimed() throws Exception {
    claim(token(dangerous, 1), 45.37, 25.55, 5)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DANGEROUS"));
    assertThat(count("progress")).isZero();
  }

  @Test
  void aProfilePendingAccountMustFinishTheProfileFirst() throws Exception {
    jdbc.update("update app_users set status = 'profile_pending' where id = ?", userId);
    redis.delete(redis.keys("user-*"));
    assertRefused(claimAtPeles(0, 5), 403, "PROFILE_INCOMPLETE");
  }

  @Test
  void aDeactivatedAccountIsBlockedByTheFilter() throws Exception {
    jdbc.update("update app_users set status = 'deactivated' where id = ?", userId);
    redis.delete(redis.keys("user-*"));
    claimAtPeles(0, 5).andExpect(status().isForbidden());
    assertThat(count("progress")).isZero();
  }

  @Test
  void aBadBodyIs400AndNoTokenIs401() throws Exception {
    mvc.perform(
            post("/claims")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"qrToken\":\"x\",\"lat\":95,\"lon\":25,\"accuracyM\":5}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/claims")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"qrToken\":\"x\",\"lat\":45,\"lon\":25}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/claims").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aStopOfTheActiveRouteKeepsItsPinnedPoints() throws Exception {
    UUID route = UUID.randomUUID();
    jdbc.update(
        "insert into routes (id, user_id, target_minutes, route_date)"
            + " values (?, ?, 60, (now() at time zone 'Europe/Bucharest')::date)",
        route,
        userId);
    jdbc.update(
        "insert into route_stops (route_id, position, attraction_id, pinned_points, pinned_name)"
            + " values (?, 1, ?, 25, 'Peleș')",
        route,
        peles);
    // A second, unclaimed stop keeps the route open, so only the pinned points are checked here.
    jdbc.update(
        "insert into route_stops (route_id, position, attraction_id, pinned_points, pinned_name)"
            + " values (?, 2, ?, 5, 'Other')",
        route,
        UUID.randomUUID());

    claimAtPeles(0, 5)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsAwarded").value(25))
        .andExpect(jsonPath("$.pointsBalance").value(25));
    assertThat(
            jdbc.queryForObject(
                "select route_id from progress where user_id = ?", UUID.class, userId))
        .isEqualTo(route);
    assertThat(
            jdbc.queryForObject(
                "select route_id from points_ledger where user_id = ?", UUID.class, userId))
        .isEqualTo(route);
  }

  @Test
  void twoScansAtTheSameTimeAwardOnce() throws Exception {
    // Warm the catalogue, so the threads do not all call the admin backend.
    claim("garbage", 45, 25, 5);
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(() -> {
            start.await();
            return claimAtPeles(0, 5).andReturn().getResponse().getStatus();
          }));
    }
    start.countDown();
    List<Integer> statuses = new ArrayList<>();
    for (Future<Integer> result : results) {
      statuses.add(result.get());
    }
    pool.shutdown();

    assertThat(statuses.stream().filter(s -> s == 201)).hasSize(1);
    assertThat(statuses.stream().filter(s -> s == 409)).hasSize(threads - 1);
    assertThat(count("progress")).isEqualTo(1);
    assertThat(count("points_ledger")).isEqualTo(1);
    assertThat(balance()).isEqualTo(10);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_events where payload->>'attractionId' = ?",
                Integer.class,
                peles.toString()))
        .isEqualTo(1);
  }

  @Test
  void theBalanceAlwaysEqualsTheLedger() throws Exception {
    claimAtPeles(0, 5).andExpect(status().isCreated());
    claim(token(reprinted, 2), 45.38, 25.56, 5)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsBalance").value(20));
    assertThat(
            jdbc.queryForObject(
                "select sum(delta) from points_ledger where user_id = ?", Integer.class, userId))
        .isEqualTo(balance());
  }

  @Test
  void theCatalogueShowsTheAttractionAsClaimedRightAfterwards() throws Exception {
    MvcResult first =
        mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer())).andReturn();
    long version =
        ((Number) JsonPath.read(first.getResponse().getContentAsString(), "$.version")).longValue();

    claimAtPeles(0, 5).andExpect(status().isCreated());

    // The old version is not answered with 304, and the flag is set.
    MvcResult after =
        mvc.perform(
                get("/attractions?version=" + version).header(HttpHeaders.AUTHORIZATION, bearer()))
            .andExpect(status().isOk())
            .andReturn();
    String json = after.getResponse().getContentAsString();
    assertThat(
            JsonPath.<List<Boolean>>read(json, "$.attractions[?(@.id == '" + peles + "')].claimed"))
        .containsExactly(true);
  }
}
