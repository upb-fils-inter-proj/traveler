package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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
import ro.upb.traveler.tourist.attractions.StubServer.Answer;
import ro.upb.traveler.tourist.auth.InternalJwtDecoder;
import ro.upb.traveler.tourist.auth.ServiceTokens;
import ro.upb.traveler.tourist.auth.TestTokens;
import ro.upb.traveler.tourist.danger.DangerReconciler;
import ro.upb.traveler.tourist.push.PushException;
import ro.upb.traveler.tourist.push.PushMessage;
import ro.upb.traveler.tourist.push.PushSender;

/**
 * The danger flow (US-09) against PostGIS and Redis with a fake admin backend: the internal call
 * with a service token, the award transaction (exactly once, claimed stops get nothing, the route
 * bonus), the cache, the alert check, the device tokens and the push. It lives in this package to
 * reuse the catalogue fixtures.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class DangerIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final StubServer ADMIN = new StubServer();
  private static final ObjectMapper JSON = new ObjectMapper();

  /** 12:00 in Bucharest on 15 December 2026. */
  private static final Instant NOON = Instant.parse("2026-12-15T10:00:00Z");

  private static final Clock CLOCK = Clock.fixed(NOON, ZoneOffset.UTC);
  private static final String TODAY = "2026-12-15";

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
  }

  /** Records the pushes; a token in {@code failing} makes the provider throw. */
  static final class RecordingSender implements PushSender {
    final List<PushMessage> sent = new CopyOnWriteArrayList<>();
    final Set<String> failing = new HashSet<>();

    @Override
    public void send(PushMessage message) throws PushException {
      if (failing.contains(message.token())) {
        throw new PushException("provider down");
      }
      sent.add(message);
    }
  }

  private static final RecordingSender SENDER = new RecordingSender();

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }

    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }

    @Bean
    @Primary
    Clock testClock() {
      return CLOCK;
    }

    @Bean
    @Primary
    PushSender testPushSender() {
      return SENDER;
    }
  }

  @AfterAll
  static void stopStubs() {
    ADMIN.close();
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private DangerReconciler reconciler;
  @Autowired private io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry breakers;

  private final UUID a = UUID.randomUUID();
  private final UUID b = UUID.randomUUID();

  private String subject;
  private UUID touristId;

  @BeforeEach
  void setUp() throws Exception {
    SENDER.sent.clear();
    SENDER.failing.clear();
    // A test that makes the admin backend fail must not leave the breaker open for the next one.
    breakers.circuitBreaker(ro.upb.traveler.tourist.resilience.Breakers.ADMIN_BACKEND).reset();
    publishCatalogue(false, null, 100);
    subject = "tourist-" + UUID.randomUUID();
    touristId =
        UUID.fromString(
            JsonPath.read(
                mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(),
                "$.userId"));
    activate(touristId, "ro");
    jdbc.update("delete from outbox_events");
  }

  private void activate(UUID user, String language) {
    jdbc.update("update app_users set status = 'active' where id = ?", user);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164, phone_verified_at,
                                   age_confirmed_at, language)
        values (?, 'Ana', 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now(), ?)
        """,
        user,
        language);
  }

  /** A tourist that is not signed in over HTTP. */
  private UUID otherTourist() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into app_users (id, oidc_issuer, oidc_subject) values (?, 'test', ?)",
        id,
        id.toString());
    activate(id, "en");
    return id;
  }

  /** The catalogue of the fake admin backend, with the danger state of attraction a. */
  private void publishCatalogue(boolean flagged, String message, int radius) throws Exception {
    answerCatalogue(flagged, message, radius);
    dropCachedCatalogue();
  }

  /** Changes what the admin backend answers, but leaves the cached copy alone. */
  private void answerCatalogue(boolean flagged, String message, int radius) throws Exception {
    InternalAttraction first = Fixtures.open(a, 45.3599, 25.5427, "Peleș", "Peles Castle");
    first.setPointValue(10);
    first.setDangerFlag(flagged);
    first.setDangerMessage(message);
    first.setDangerRadiusM(radius);
    InternalAttraction second = Fixtures.open(b, 45.3610, 25.5427, "Bran", "Bran Castle");
    second.setPointValue(20);
    String catalogue = JSON.writeValueAsString(Fixtures.changes(7, first, second));
    ADMIN.answer(path ->
        path.startsWith("/internal/v1/attractions") ? Answer.json(catalogue) : Answer.status(404));
  }

  private long catalogueVersion() throws Exception {
    Number version =
        JsonPath.read(
            mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.version");
    return version.longValue();
  }

  private void dropCachedCatalogue() {
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
  }

  private String bearer() {
    return "Bearer " + TOKENS.token(subject);
  }

  private ResultActions flag(UUID attraction, boolean flagged, String message) throws Exception {
    String body =
        flagged
            ? "{\"dangerFlag\":true,\"dangerMessage\":\"" + message + "\",\"dangerRadiusM\":150}"
            : "{\"dangerFlag\":false,\"dangerRadiusM\":150}";
    return mvc.perform(
        post("/internal/v1/attractions/" + attraction + "/danger")
            .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer())
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  /** An active route of today with the given stops (attraction, pinned points). */
  private UUID route(UUID user, Object[]... stops) {
    return routeCreatedAt("2026-12-15T09:00:00Z", user, stops);
  }

  private UUID routeCreatedAt(String createdAt, UUID user, Object[]... stops) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into routes (id, user_id, target_minutes, total_minutes, route_date, created_at)"
            + " values (?, ?, 60, 45, ?::date, ?::timestamptz)",
        id,
        user,
        TODAY,
        createdAt);
    int position = 1;
    for (Object[] stop : stops) {
      jdbc.update(
          "insert into route_stops (route_id, position, attraction_id, pinned_points, pinned_name,"
              + " lat, lon) values (?, ?, ?, ?, 'Stop', 45.36, 25.54)",
          id,
          position++,
          stop[0],
          stop[1]);
    }
    return id;
  }

  private void claimed(UUID user, UUID attraction, int points) {
    jdbc.update(
        "insert into progress (user_id, attraction_id, points_awarded, source) values (?, ?, ?, 'scan')",
        user,
        attraction,
        points);
    jdbc.update(
        "update user_profiles set points_balance = points_balance + ? where user_id = ?",
        points,
        user);
  }

  private int balance(UUID user) {
    return jdbc.queryForObject(
        "select points_balance from user_profiles where user_id = ?", Integer.class, user);
  }

  private int ledgerSum(UUID user) {
    return jdbc.queryForObject(
        "select coalesce(sum(delta), 0) from points_ledger where user_id = ?", Integer.class, user);
  }

  private int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  private void registerToken(UUID user, String platform, String token) {
    jdbc.update(
        "insert into device_tokens (user_id, platform, token) values (?, ?, ?)",
        user,
        platform,
        token);
  }

  @Test
  void flaggingAwardsTheRouteUsersExactlyOnceAndNotClaimedStopsTwice() throws Exception {
    UUID u1 = touristId;
    UUID u2 = otherTourist(); // has a and b on the route, claimed a already
    UUID u3 = otherTourist(); // has no route
    UUID u4 = otherTourist(); // route without a
    route(u1, new Object[] {a, 40}, new Object[] {b, 20});
    route(u2, new Object[] {a, 10});
    claimed(u2, a, 10);
    route(u4, new Object[] {b, 20});

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(1))
        .andExpect(jsonPath("$.pointsAwarded").value(40));

    // The pinned points, not the current 10.
    assertThat(balance(u1)).isEqualTo(40);
    assertThat(ledgerSum(u1)).isEqualTo(40);
    assertThat(
            count(
                "select count(*) from points_ledger where user_id = ? and reason = 'danger_award'"
                    + " and delta = 40 and attraction_id = ? and route_id is not null",
                u1,
                a))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from progress where user_id = ? and attraction_id = ?"
                    + " and source = 'danger_award' and points_awarded = 40 and distance_m is null",
                u1,
                a))
        .isEqualTo(1);
    // The stop counts as done, the route stays active (b is left).
    mvc.perform(get("/routes/current").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stops[0].claimed").value(true))
        .andExpect(jsonPath("$.stops[1].claimed").value(false))
        .andExpect(jsonPath("$.stopsLeft").value(1));
    // Nobody else got anything.
    assertThat(balance(u2)).isEqualTo(10);
    assertThat(count("select count(*) from points_ledger where user_id in (?, ?)", u3, u4))
        .isZero();
    assertThat(count("select count(*) from progress where user_id in (?, ?)", u3, u4)).isZero();

    // The same state again changes nothing.
    flag(a, true, "Drum închis")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(0))
        .andExpect(jsonPath("$.pointsAwarded").value(0));
    assertThat(balance(u1)).isEqualTo(40);
    assertThat(count("select count(*) from points_ledger where user_id = ?", u1)).isEqualTo(1);
    // A danger award is not a visit: no claim event.
    assertThat(count("select count(*) from outbox_events where type = 'claim'")).isZero();
  }

  @Test
  void theLastStopCompletesTheRouteAndPaysTheBonus() throws Exception {
    UUID routeId = route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    claimed(touristId, b, 20);

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis")
        .andExpect(jsonPath("$.affectedTourists").value(1))
        .andExpect(jsonPath("$.pointsAwarded").value(40));

    // 50% of the pinned 40 + 20 = 30 on top of the 20 and the 40.
    assertThat(balance(touristId)).isEqualTo(90);
    // The ledger of this user holds the 40 and the bonus 30; the 20 of b was set by hand.
    assertThat(ledgerSum(touristId)).isEqualTo(70);
    assertThat(
            count(
                "select count(*) from routes where id = ? and status = 'completed'"
                    + " and bonus_points = 30",
                routeId))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from points_ledger where user_id = ? and reason = 'route_bonus'"
                    + " and delta = 30 and route_id = ?",
                touristId,
                routeId))
        .isEqualTo(1);
    assertThat(count("select count(*) from outbox_events where type = 'route_completed'"))
        .isEqualTo(1);

    flag(a, true, "Drum închis").andExpect(jsonPath("$.pointsAwarded").value(0));
    assertThat(balance(touristId)).isEqualTo(90);
    assertThat(count("select count(*) from outbox_events where type = 'route_completed'"))
        .isEqualTo(1);
  }

  @Test
  void theNextAttractionsAnswerShowsTheFlagAtOnceAndTheClearRestoresIt() throws Exception {
    // Prime the cache with the unflagged catalogue.
    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(false));

    publishCatalogue(true, "Drum închis", 150);
    // The cache of the first call is still fresh: only the evict can make this visible now.
    redis
        .opsForValue()
        .set(CatalogCache.freshKey(Language.RO), "{\"version\":1,\"attractions\":[]}");
    flag(a, true, "Drum închis").andExpect(status().isOk());

    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(true))
        .andExpect(
            jsonPath("$.attractions[?(@.id == '" + a + "')].dangerMessage").value("Drum închis"));

    publishCatalogue(false, null, 150);
    flag(a, false, null)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(0))
        .andExpect(jsonPath("$.pointsAwarded").value(0));

    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(false));
  }

  @Test
  void clearingTheFlagTakesNoPointsBack() throws Exception {
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(jsonPath("$.pointsAwarded").value(40));

    publishCatalogue(false, null, 150);
    flag(a, false, null).andExpect(status().isOk());

    assertThat(balance(touristId)).isEqualTo(40);
    assertThat(
            count(
                "select count(*) from danger_alerts where attraction_id = ? and cleared_at is not null",
                a))
        .isEqualTo(1);
  }

  @Test
  void whenTheAdminBackendIsDownTheCachedCopyIsPatched() throws Exception {
    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk());
    ADMIN.answer(path -> Answer.status(500));

    flag(a, true, "Drum închis").andExpect(status().isOk());

    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(true))
        .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerRadiusM").value(150));
  }

  @Test
  void aPhoneWithThePreFlagVersionGetsTheFlagEvenWhenTheAdminBackendIsDown() throws Exception {
    long before = catalogueVersion();
    mvc.perform(
            get("/attractions")
                .param("version", String.valueOf(before))
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotModified());
    ADMIN.answer(path -> Answer.status(500));

    flag(a, true, "Drum închis").andExpect(status().isOk());

    String flagged =
        mvc.perform(
                get("/attractions")
                    .param("version", String.valueOf(before))
                    .header(HttpHeaders.AUTHORIZATION, bearer()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    long flaggedVersion = ((Number) JsonPath.read(flagged, "$.version")).longValue();
    assertThat(flaggedVersion).isNotEqualTo(before);
    // The phone that now holds the flagged version is current.
    mvc.perform(
            get("/attractions")
                .param("version", String.valueOf(flaggedVersion))
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotModified());

    // Clearing the flag, again with the admin backend down, changes the version again.
    flag(a, false, null).andExpect(status().isOk());
    String cleared =
        mvc.perform(
                get("/attractions")
                    .param("version", String.valueOf(flaggedVersion))
                    .header(HttpHeaders.AUTHORIZATION, bearer()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attractions[?(@.id == '" + a + "')].dangerFlag").value(false))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(((Number) JsonPath.read(cleared, "$.version")).longValue())
        .isNotEqualTo(flaggedVersion);
  }

  @Test
  void theReconcilerPicksUpAPendingFlagWithoutWaitingForTheCatalogueCache() throws Exception {
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    // The 60 s copy of the unflagged catalogue is fresh and the admin call never arrived.
    catalogueVersion();
    assertThat(redis.hasKey(CatalogCache.freshKey(Language.RO))).isTrue();
    answerCatalogue(true, "Drum închis", 150);

    reconciler.reconcile();

    assertThat(balance(touristId)).isEqualTo(40);
    // And the clear is picked up the same way.
    answerCatalogue(false, null, 150);
    reconciler.reconcile();
    assertThat(
            count(
                "select count(*) from danger_alerts where attraction_id = ? and cleared_at is not null",
                a))
        .isEqualTo(1);
  }

  @Test
  void aNewRouteDoesNotIncludeAFlaggedAttraction() throws Exception {
    String request = "{\"lat\":45.3595,\"lon\":25.5427,\"durationMinutes\":60}";
    mvc.perform(
            post("/routes")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.stops[?(@.attractionId == '" + a + "')]").isNotEmpty());

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(status().isOk());

    mvc.perform(
            post("/routes")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.stops[?(@.attractionId == '" + a + "')]").isEmpty())
        .andExpect(jsonPath("$.stops[?(@.attractionId == '" + b + "')]").isNotEmpty());
  }

  @Test
  void anUnknownAttractionIs404WithTheCode() throws Exception {
    flag(UUID.randomUUID(), true, "x")
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ATTRACTION_NOT_FOUND"));
  }

  @Test
  void theInternalCallNeedsTheServiceToken() throws Exception {
    mvc.perform(
            post("/internal/v1/attractions/" + a + "/danger")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dangerFlag\":false,\"dangerRadiusM\":150}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theAlertCheckShowsTheAlertOfAnAttractionOnTheRouteOnce() throws Exception {
    UUID u2 = otherTourist();
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    route(u2, new Object[] {b, 20});

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(status().isOk());

    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts.length()").value(1))
        .andExpect(jsonPath("$.alerts[0].attractionId").value(a.toString()))
        .andExpect(jsonPath("$.alerts[0].name").value("Peleș"))
        .andExpect(jsonPath("$.alerts[0].dangerMessage").value("Drum închis"))
        .andExpect(jsonPath("$.alerts[0].dangerRadiusM").value(150))
        .andExpect(jsonPath("$.alerts[0].location.lat").value(45.3599))
        .andExpect(jsonPath("$.alerts[0].location.lon").value(25.5427))
        .andExpect(jsonPath("$.alerts[0].flaggedAt").value("2026-12-15T10:00:00Z"))
        .andExpect(jsonPath("$.alerts[0].pointsAwarded").value(40))
        .andExpect(jsonPath("$.serverTime").value("2026-12-15T09:59:55Z"));

    // Polling with the time of the flag asks for newer alerts only.
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T10:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts").isEmpty());

    // A tourist whose route does not have a sees nothing.
    jdbc.update("update routes set status = 'dismissed' where user_id = ?", touristId);
    route(touristId, new Object[] {b, 20});
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts").isEmpty());
  }

  @Test
  void theAlertCheckIs204WithoutAnActiveRouteAndTheAlertEndsWithTheFlag() throws Exception {
    mvc.perform(get("/routes/current/alerts").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNoContent());

    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    claimed(touristId, a, 5); // a claimed by a scan: no award, but the alert is still current
    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(jsonPath("$.affectedTourists").value(0));
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts[0].pointsAwarded").value(0));

    publishCatalogue(false, null, 150);
    flag(a, false, null).andExpect(status().isOk());
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts").isEmpty());
  }

  @Test
  void withoutSinceOnlyAlertsFlaggedAfterTheRouteWasMadeAreShown() throws Exception {
    // A warning from 08:00 (still active) and the route made at 09:00: the first poll of the app
    // has no since and must not show the older warning.
    jdbc.update(
        "insert into danger_alerts (attraction_id, name_ro, name_en, lat, lon, danger_message,"
            + " danger_radius_m, flagged_at) values (?, 'Peleș', 'Peles Castle', 45.36, 25.54,"
            + " 'Vechi', 100, '2026-12-15T08:00:00Z')",
        a);
    routeCreatedAt("2026-12-15T09:00:00Z", touristId, new Object[] {a, 40}, new Object[] {b, 20});

    mvc.perform(get("/routes/current/alerts").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts").isEmpty());

    // The same warning is shown when the route was made before it, also without since.
    jdbc.update(
        "update routes set created_at = '2026-12-15T07:30:00Z' where user_id = ?", touristId);
    mvc.perform(get("/routes/current/alerts").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts.length()").value(1))
        .andExpect(jsonPath("$.alerts[0].dangerMessage").value("Vechi"));

    // A flag after the route was made is shown on the first poll.
    jdbc.update(
        "update routes set created_at = '2026-12-15T09:00:00Z' where user_id = ?", touristId);
    publishCatalogue(true, "Nou", 150);
    flag(a, true, "Nou").andExpect(status().isOk());
    mvc.perform(get("/routes/current/alerts").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts.length()").value(1))
        .andExpect(jsonPath("$.alerts[0].dangerMessage").value("Nou"));
  }

  @Test
  void aRouteMadeNowIsStampedWithTheApplicationClock() throws Exception {
    mvc.perform(
            post("/routes")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":45.3595,\"lon\":25.5427,\"durationMinutes\":60}"))
        .andExpect(status().isCreated());

    assertThat(
            count(
                "select count(*) from routes where user_id = ? and status = 'active'"
                    + " and created_at = '2026-12-15T10:00:00Z'::timestamptz",
                touristId))
        .isEqualTo(1);
  }

  @Test
  void theAlertNameFollowsTheLanguageOfTheProfile() throws Exception {
    jdbc.update("update user_profiles set language = 'en' where user_id = ?", touristId);
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    publishCatalogue(true, "Closed", 150);
    flag(a, true, "Closed").andExpect(status().isOk());

    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts[0].name").value("Peles Castle"));
  }

  @Test
  void aBadSinceIs400() throws Exception {
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "yesterday")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void deviceTokensAreUpsertedMovedAndDeletedByTheirOwner() throws Exception {
    String token = "token-" + UUID.randomUUID();
    putToken("android", token).andExpect(status().isNoContent());
    putToken("ios", token).andExpect(status().isNoContent());

    assertThat(
            count(
                "select count(*) from device_tokens where token = ? and user_id = ?"
                    + " and platform = 'ios'",
                token,
                touristId))
        .isEqualTo(1);

    // Another tourist deletes it: nothing happens.
    UUID other = otherTourist();
    registerToken(other, "android", "other-" + other);
    mvc.perform(
            delete("/me/device-token")
                .param("token", "other-" + other)
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNoContent());
    assertThat(count("select count(*) from device_tokens where token = ?", "other-" + other))
        .isEqualTo(1);

    mvc.perform(
            delete("/me/device-token")
                .param("token", token)
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNoContent());
    assertThat(count("select count(*) from device_tokens where token = ?", token)).isZero();

    putToken("web", token).andExpect(status().isBadRequest());
  }

  @Test
  void aTokenOfAnotherAccountMovesToTheNewOwner() throws Exception {
    UUID previous = otherTourist();
    String token = "shared-" + UUID.randomUUID();
    registerToken(previous, "android", token);

    putToken("android", token).andExpect(status().isNoContent());

    assertThat(
            count(
                "select count(*) from device_tokens where token = ? and user_id = ?",
                token,
                touristId))
        .isEqualTo(1);
  }

  @Test
  void theTokensDieWithTheAccount() {
    UUID user = otherTourist();
    registerToken(user, "android", "gone-" + user);

    jdbc.update("delete from app_users where id = ?", user);

    assertThat(count("select count(*) from device_tokens where token = ?", "gone-" + user))
        .isZero();
  }

  private ResultActions putToken(String platform, String token) throws Exception {
    return mvc.perform(
        put("/me/device-token")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(JSON.writeValueAsString(Map.of("platform", platform, "token", token))));
  }

  @Test
  void everyDeviceOfAnAffectedTouristGetsOnePushInTheirLanguage() throws Exception {
    UUID english = otherTourist();
    route(touristId, new Object[] {a, 40});
    route(english, new Object[] {a, 40});
    registerToken(touristId, "android", "ro-android-" + touristId);
    registerToken(touristId, "ios", "ro-ios-" + touristId);
    registerToken(english, "android", "en-android-" + english);
    UUID bystander = otherTourist();
    registerToken(bystander, "android", "bystander-" + bystander);

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(jsonPath("$.affectedTourists").value(2));

    assertThat(SENDER.sent).hasSize(3);
    assertThat(SENDER.sent)
        .filteredOn(m -> m.userId().equals(touristId))
        .hasSize(2)
        .allSatisfy(m -> {
          assertThat(m.title()).isEqualTo("Atenție: Peleș");
          assertThat(m.body()).isEqualTo("Drum închis");
          assertThat(m.data())
              .containsEntry("type", "danger")
              .containsEntry("attractionId", a.toString());
        });
    assertThat(SENDER.sent)
        .filteredOn(m -> m.userId().equals(english))
        .singleElement()
        .satisfies(m -> assertThat(m.title()).isEqualTo("Warning: Peles Castle"));
    assertThat(SENDER.sent).noneMatch(m -> m.userId().equals(bystander));

    // The same state again sends nothing.
    SENDER.sent.clear();
    flag(a, true, "Drum închis").andExpect(jsonPath("$.affectedTourists").value(0));
    assertThat(SENDER.sent).isEmpty();
  }

  @Test
  void aPushThatFailsNeverFailsTheCallOrTheAward() throws Exception {
    // Two stops: with only a, the award would complete the route and add the 50% bonus (60).
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    registerToken(touristId, "android", "failing-" + touristId);
    registerToken(touristId, "ios", "working-" + touristId);
    SENDER.failing.add("failing-" + touristId);

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(1));

    assertThat(balance(touristId)).isEqualTo(40);
    assertThat(SENDER.sent)
        .singleElement()
        .satisfies(m -> assertThat(m.token()).startsWith("working-"));
  }

  @Test
  void aFlagTheAdminBackendCouldNotDeliverIsPickedUpFromTheCatalogue() throws Exception {
    route(touristId, new Object[] {a, 40}, new Object[] {b, 20});
    registerToken(touristId, "android", "late-" + touristId);

    // The admin backend stored the flag, but its call never arrived.
    publishCatalogue(true, "Drum închis", 150);
    reconciler.reconcile();

    assertThat(balance(touristId)).isEqualTo(40);
    assertThat(SENDER.sent).hasSize(1);
    mvc.perform(
            get("/routes/current/alerts")
                .param("since", "2026-12-15T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(jsonPath("$.alerts.length()").value(1));

    // And a late call for the same state awards nothing twice.
    flag(a, true, "Drum închis").andExpect(jsonPath("$.affectedTourists").value(0));
    reconciler.reconcile();
    assertThat(balance(touristId)).isEqualTo(40);
    assertThat(SENDER.sent).hasSize(1);
  }

  @Test
  void aRouteOfAnEarlierDayIsNotAwarded() throws Exception {
    UUID old = route(touristId, new Object[] {a, 40});
    jdbc.update("update routes set route_date = '2026-12-14' where id = ?", old);

    publishCatalogue(true, "Drum închis", 150);
    flag(a, true, "Drum închis").andExpect(jsonPath("$.affectedTourists").value(0));

    assertThat(balance(touristId)).isZero();
  }
}
