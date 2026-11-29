package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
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

/**
 * Recommended routes against PostGIS and Redis with a fake admin backend: generate, claim the stops
 * in any order, the bonus, dismiss, expiry at the end of the local day (a settable clock), replace
 * and pinned points. It lives in this package to reuse the claim fixtures of ClaimsIT.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RoutesIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final StubServer ADMIN = new StubServer();
  private static final KeyPair QR_KEYS = QrTokens.newKeyPair();
  private static final ObjectMapper JSON = new ObjectMapper();

  /** 12:00 in Bucharest on 15 December 2026 (UTC+2). */
  private static final Instant NOON = Instant.parse("2026-12-15T10:00:00Z");

  private static final SettableClock CLOCK = new SettableClock(NOON);

  // About 120 m apart on one meridian, 15 minutes of visiting each.
  private static final double[] A = {45.3599, 25.5427};
  private static final double[] B = {45.3610, 25.5427};
  private static final double[] C = {45.3620, 25.5427};
  private static final double[] START = {45.3595, 25.5427};
  // About 7 km away: never part of a 60 minute route from START.
  private static final double[] FAR = {45.4200, 25.5427};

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
    registry.add("traveler.attractions.retry-backoff", () -> "0s");
    registry.add("traveler.scheduling.enabled", () -> "false");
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

    @Bean
    @Primary
    Clock testClock() {
      return CLOCK;
    }
  }

  /** A clock the test moves. */
  static final class SettableClock extends Clock {
    private volatile Instant now;

    SettableClock(Instant start) {
      this.now = start;
    }

    void set(Instant instant) {
      this.now = instant;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  @AfterAll
  static void stopStubs() {
    ADMIN.close();
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;

  private final UUID a = UUID.randomUUID();
  private final UUID b = UUID.randomUUID();
  private final UUID c = UUID.randomUUID();
  private final UUID far = UUID.randomUUID();
  private final UUID closed = UUID.randomUUID();
  private final UUID dangerous = UUID.randomUUID();

  private String subject;
  private UUID userId;

  @BeforeEach
  void setUp() throws Exception {
    CLOCK.set(NOON);
    publishCatalogue(10, StatusEnum.OPEN);
    subject = "tourist-" + UUID.randomUUID();
    userId =
        UUID.fromString(
            JsonPath.read(
                mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(),
                "$.userId"));
    jdbc.update("update app_users set status = 'active' where id = ?", userId);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at)
        values (?, 'Ana', 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now())
        """,
        userId);
    redis.delete(redis.keys("user-*"));
    jdbc.update("delete from outbox_events");
  }

  /** Replaces the catalogue of the fake admin backend and drops the cached copy. */
  private void publishCatalogue(int pointsOfA, StatusEnum statusOfA) throws Exception {
    InternalAttraction first = stop(a, A, "Alfa", "Alpha", pointsOfA);
    first.setStatus(statusOfA);
    InternalAttraction danger =
        stop(dangerous, new double[] {45.3601, 25.5427}, "Pericol", "Danger", 10);
    danger.setDangerFlag(true);
    InternalAttraction shut = stop(closed, new double[] {45.3602, 25.5427}, "Închis", "Closed", 10);
    shut.setStatus(StatusEnum.CLOSED);
    String catalogue =
        JSON.writeValueAsString(
            Fixtures.changes(
                7,
                first,
                stop(b, B, "Bravo", "Bravo", 20),
                stop(c, C, "Charlie", "Charlie", 30),
                stop(far, FAR, "Departe", "Far", 10),
                danger,
                shut));
    ADMIN.answer(path ->
        path.startsWith("/internal/v1/attractions") ? Answer.json(catalogue) : Answer.status(404));
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
  }

  private static InternalAttraction stop(UUID id, double[] at, String ro, String en, int points) {
    InternalAttraction attraction = Fixtures.open(id, at[0], at[1], ro, en);
    attraction.setPointValue(points);
    attraction.setVisitMinutes(15);
    return attraction;
  }

  private String bearer() {
    return "Bearer " + TOKENS.token(subject);
  }

  private ResultActions generate(double[] from, int minutes) throws Exception {
    return mvc.perform(
        post("/routes")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                JSON.writeValueAsString(
                    Map.of("lat", from[0], "lon", from[1], "durationMinutes", minutes))));
  }

  private ResultActions current() throws Exception {
    return mvc.perform(get("/routes/current").header(HttpHeaders.AUTHORIZATION, bearer()));
  }

  private ResultActions claim(UUID attraction, double[] at) throws Exception {
    return mvc.perform(
        post("/claims")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                JSON.writeValueAsString(
                    Map.of(
                        "qrToken",
                        QrTokens.sign(QR_KEYS.getPrivate(), attraction, 1),
                        "lat",
                        at[0],
                        "lon",
                        at[1],
                        "accuracyM",
                        5))));
  }

  private int balance() {
    return jdbc.queryForObject(
        "select points_balance from user_profiles where user_id = ?", Integer.class, userId);
  }

  private int count(String sql) {
    return jdbc.queryForObject(sql, Integer.class);
  }

  /** Ledger rows of this test's user only: the database is shared by all tests of the class. */
  private int ledgerCount(String condition) {
    return jdbc.queryForObject(
        "select count(*) from points_ledger where user_id = ? and " + condition,
        Integer.class,
        userId);
  }

  private int routesWithStatus(String status) {
    return jdbc.queryForObject(
        "select count(*) from routes where user_id = ? and status = ?",
        Integer.class,
        userId,
        status);
  }

  private List<String> stopIds(ResultActions result) throws Exception {
    return JsonPath.read(
        result.andReturn().getResponse().getContentAsString(), "$.stops[*].attractionId");
  }

  @Test
  void generateClaimInAnyOrderThenTheBonusIsPaid() throws Exception {
    ResultActions created = generate(START, 60);
    created
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.durationMinutes").value(60))
        .andExpect(jsonPath("$.stops.length()").value(3))
        .andExpect(jsonPath("$.stopsLeft").value(3))
        .andExpect(jsonPath("$.stops[0].attractionId").value(a.toString()))
        .andExpect(jsonPath("$.stops[0].order").value(1))
        .andExpect(jsonPath("$.stops[0].pinnedPoints").value(10))
        .andExpect(jsonPath("$.stops[0].location.lat").value(A[0]))
        .andExpect(jsonPath("$.stops[0].name").value("Alfa"))
        .andExpect(jsonPath("$.stops[1].attractionId").value(b.toString()))
        .andExpect(jsonPath("$.stops[2].attractionId").value(c.toString()))
        .andExpect(jsonPath("$.expiresAt").value("2026-12-16T00:00:00+02:00"));
    int total =
        JsonPath.read(created.andReturn().getResponse().getContentAsString(), "$.totalMinutes");
    assertThat(total).isBetween(45, 60);
    UUID routeId =
        UUID.fromString(
            JsonPath.read(created.andReturn().getResponse().getContentAsString(), "$.id"));

    // The last stop first, then the first, then the middle one.
    claim(c, C)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsAwarded").value(30))
        .andExpect(jsonPath("$.routeCompleted").value(false))
        .andExpect(jsonPath("$.bonusPoints").value(0));
    current()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stopsLeft").value(2))
        .andExpect(jsonPath("$.stops[2].claimed").value(true))
        .andExpect(jsonPath("$.stops[0].claimed").value(false));
    claim(a, A)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.routeCompleted").value(false));
    current().andExpect(jsonPath("$.stopsLeft").value(1));
    assertThat(balance()).isEqualTo(40);

    // The last stop completes the route: 50% of 10 + 20 + 30 = 30, on top of the 20 of the claim.
    claim(b, B)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsAwarded").value(20))
        .andExpect(jsonPath("$.routeCompleted").value(true))
        .andExpect(jsonPath("$.bonusPoints").value(30))
        .andExpect(jsonPath("$.pointsBalance").value(90));

    assertThat(balance()).isEqualTo(90);
    assertThat(
            jdbc.queryForObject(
                "select sum(delta) from points_ledger where user_id = ?", Integer.class, userId))
        .isEqualTo(90);
    Map<String, Object> bonus =
        jdbc.queryForMap(
            "select delta, route_id, attraction_id from points_ledger"
                + " where user_id = ? and reason = 'route_bonus'",
            userId);
    assertThat(bonus.get("delta")).isEqualTo(30);
    assertThat(bonus.get("route_id")).isEqualTo(routeId);
    assertThat(bonus.get("attraction_id")).isNull();
    assertThat(ledgerCount("reason = 'claim' and route_id is not null")).isEqualTo(3);
    Map<String, Object> route = jdbc.queryForMap("select * from routes where id = ?", routeId);
    assertThat(route.get("status")).isEqualTo("completed");
    assertThat(route.get("bonus_points")).isEqualTo(30);
    current().andExpect(status().isNoContent());

    assertThat(count("select count(*) from outbox_events where type = 'route_generated'"))
        .isEqualTo(1);
    String completed =
        jdbc.queryForObject(
            "select payload::text from outbox_events where type = 'route_completed'", String.class);
    assertThat(JsonPath.<Integer>read(completed, "$.bonusPoints")).isEqualTo(30);
    assertThat(JsonPath.<List<String>>read(completed, "$.attractionIds"))
        .containsExactly(a.toString(), b.toString(), c.toString());
    assertThat(completed).doesNotContain(userId.toString()).doesNotContain(routeId.toString());
    assertThat(count("select count(*) from outbox_events where type = 'route_completed'"))
        .isEqualTo(1);
  }

  @Test
  void theGeneratedEventIsAnonymous() throws Exception {
    String created = generate(START, 60).andReturn().getResponse().getContentAsString();
    String routeId = JsonPath.read(created, "$.id");

    String payload =
        jdbc.queryForObject(
            "select payload::text from outbox_events where type = 'route_generated'", String.class);
    assertThat(JsonPath.<Map<String, Object>>read(payload, "$").keySet())
        .containsExactlyInAnyOrder("attractionIds", "durationMinutes");
    assertThat(JsonPath.<Integer>read(payload, "$.durationMinutes")).isEqualTo(60);
    assertThat(JsonPath.<List<String>>read(payload, "$.attractionIds"))
        .containsExactly(a.toString(), b.toString(), c.toString());
    assertThat(payload)
        .doesNotContain(userId.toString())
        .doesNotContain(routeId)
        .doesNotContain(subject);
  }

  @Test
  void aRouteSkipsClaimedClosedAndDangerousAttractions() throws Exception {
    claim(a, A).andExpect(status().isCreated());

    ResultActions created = generate(START, 120);
    List<String> ids = stopIds(created);
    assertThat(ids).containsExactly(b.toString(), c.toString());
    assertThat(ids).doesNotContain(closed.toString(), dangerous.toString(), a.toString());
  }

  @Test
  void claimingOffTheRouteLeavesTheRouteAlone() throws Exception {
    generate(START, 60).andExpect(status().isCreated());

    claim(far, FAR)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsAwarded").value(10))
        .andExpect(jsonPath("$.routeCompleted").value(false));

    assertThat(
            jdbc.queryForObject(
                "select route_id from progress where user_id = ? and attraction_id = ?",
                UUID.class,
                userId,
                far))
        .isNull();
    current()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stopsLeft").value(3))
        .andExpect(jsonPath("$.stops.length()").value(3))
        .andExpect(jsonPath("$.stops[0].claimed").value(false));
    assertThat(routesWithStatus("active")).isEqualTo(1);
  }

  @Test
  void dismissingHasNoPenaltyAndNoConfirmation() throws Exception {
    claim(far, FAR).andExpect(status().isCreated());
    int before = balance();
    int ledgerBefore = ledgerCount("true");
    generate(START, 60).andExpect(status().isCreated());

    mvc.perform(delete("/routes/current").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNoContent());
    mvc.perform(delete("/routes/current").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNoContent());

    assertThat(balance()).isEqualTo(before);
    assertThat(ledgerCount("true")).isEqualTo(ledgerBefore);
    assertThat(routesWithStatus("dismissed")).isEqualTo(1);
    assertThat(routesWithStatus("active")).isZero();
    current().andExpect(status().isNoContent());
    // After a dismissal the stops are claimed at their normal value and nothing completes.
    claim(a, A).andExpect(jsonPath("$.routeCompleted").value(false));
  }

  @Test
  void aNewRouteReplacesTheOldOneWithoutPenalty() throws Exception {
    String first = generate(START, 120).andReturn().getResponse().getContentAsString();
    assertThat(JsonPath.<List<?>>read(first, "$.stops")).hasSize(3);

    String second =
        generate(START, 30)
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(JsonPath.<String>read(second, "$.id"))
        .isNotEqualTo(JsonPath.<String>read(first, "$.id"));
    assertThat(JsonPath.<Integer>read(second, "$.durationMinutes")).isEqualTo(30);
    assertThat(routesWithStatus("active")).isEqualTo(1);
    assertThat(routesWithStatus("dismissed")).isEqualTo(1);
    assertThat(balance()).isZero();
    current().andExpect(jsonPath("$.id").value(JsonPath.<String>read(second, "$.id")));
    assertThat(count("select count(*) from outbox_events where type = 'route_generated'"))
        .isEqualTo(2);
  }

  @Test
  void nothingInReachGives200WithAReasonAndEndsTheOldRoute() throws Exception {
    generate(START, 60).andExpect(status().isCreated());
    int events = count("select count(*) from outbox_events where type = 'route_generated'");

    // 500 km away: no attraction fits any duration.
    generate(new double[] {50.0, 25.5427}, 120)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stops").isEmpty())
        .andExpect(jsonPath("$.reason").value("NO_ATTRACTIONS_IN_REACH"));

    assertThat(routesWithStatus("active")).isZero();
    assertThat(count("select count(*) from outbox_events where type = 'route_generated'"))
        .isEqualTo(events);
  }

  @Test
  void aRouteExpiresAtTheEndOfTheLocalDay() throws Exception {
    generate(START, 60).andExpect(status().isCreated());

    // 23:30 in Bucharest: still the same day.
    CLOCK.set(Instant.parse("2026-12-15T21:30:00Z"));
    current().andExpect(status().isOk());

    // 00:30 the next day in Bucharest (22:30 UTC): expired, without penalty.
    CLOCK.set(Instant.parse("2026-12-15T22:30:00Z"));
    current().andExpect(status().isNoContent());
    assertThat(routesWithStatus("expired")).isEqualTo(1);
    assertThat(routesWithStatus("active")).isZero();
    assertThat(balance()).isZero();
  }

  @Test
  void aClaimAfterTheEndOfTheDayDoesNotCountForTheOldRoute() throws Exception {
    generate(START, 60).andExpect(status().isCreated());
    claim(a, A).andExpect(status().isCreated());
    claim(b, B).andExpect(status().isCreated());

    CLOCK.set(Instant.parse("2026-12-15T22:30:00Z"));
    // The last stop the next day: no bonus, the route expired instead.
    claim(c, C)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.pointsAwarded").value(30))
        .andExpect(jsonPath("$.routeCompleted").value(false))
        .andExpect(jsonPath("$.bonusPoints").value(0));

    assertThat(routesWithStatus("expired")).isEqualTo(1);
    assertThat(routesWithStatus("completed")).isZero();
    assertThat(ledgerCount("reason = 'route_bonus'")).isZero();
    assertThat(count("select count(*) from outbox_events where type = 'route_completed'")).isZero();
  }

  @Test
  void pinnedPointsStayWhenTheCatalogueChanges() throws Exception {
    generate(START, 60).andExpect(status().isCreated());

    // An administrator doubles the points of the first stop and the cache refreshes.
    publishCatalogue(99, StatusEnum.OPEN);

    current()
        .andExpect(jsonPath("$.stops[0].pinnedPoints").value(10))
        .andExpect(jsonPath("$.stops.length()").value(3));
    claim(a, A).andExpect(status().isCreated()).andExpect(jsonPath("$.pointsAwarded").value(10));
    assertThat(
            jdbc.queryForObject(
                "select pinned_points from route_stops where attraction_id = ?", Integer.class, a))
        .isEqualTo(10);
  }

  @Test
  void aStopThatClosesAfterTheRouteWasMadeCanStillBeClaimedAndCompletesIt() throws Exception {
    generate(START, 60).andExpect(status().isCreated());

    // An administrator closes the first stop; the cache refreshes.
    publishCatalogue(10, StatusEnum.CLOSED);

    claim(a, A).andExpect(status().isCreated()).andExpect(jsonPath("$.pointsAwarded").value(10));
    claim(b, B).andExpect(status().isCreated());
    claim(c, C)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.routeCompleted").value(true))
        .andExpect(jsonPath("$.bonusPoints").value(30));
    assertThat(balance()).isEqualTo(90);
  }

  @Test
  void aClosedAttractionOffTheRouteIsStillRefused() throws Exception {
    generate(START, 60).andExpect(status().isCreated());
    publishCatalogue(10, StatusEnum.CLOSED);
    // The far attraction is not a stop; make it closed by claiming the closed fixture instead.
    claim(closed, new double[] {45.3602, 25.5427})
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CLOSED"));
  }

  @Test
  void aBadRequestIs400() throws Exception {
    mvc.perform(
            post("/routes")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":45.36,\"lon\":25.54,\"durationMinutes\":45}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/routes").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized());
  }
}
