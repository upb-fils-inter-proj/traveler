package ro.upb.traveler.tourist.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.SchedulingConfig;
import ro.upb.traveler.tourist.auth.TestTokens;

/** POST /me/location, the history rule and the cleanup against PostgreSQL (PostGIS) and Redis. */
@SpringBootTest(properties = "traveler.location.cleanup.batch-size=2")
@AutoConfigureMockMvc
@Testcontainers
class LocationIT {

  private static final TestTokens TOKENS = new TestTokens();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  /** The tokens are checked against the real time, so the fake clock starts at the real time. */
  static final MutableClock CLOCK = new MutableClock(Instant.now());

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }

    @Bean
    @Primary
    java.time.Clock testClock() {
      return CLOCK;
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private LocationService service;
  @Autowired private LocationCleanup cleanup;
  @Autowired private DataSource dataSource;

  @BeforeEach
  void resetClock() {
    CLOCK.set(Instant.now());
  }

  private String bearer(String subject) {
    return "Bearer " + TOKENS.token(subject);
  }

  /** Starts a session for a new account and returns its id. */
  private UUID newUser(String subject) throws Exception {
    String body =
        mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return UUID.fromString(JsonPath.read(body, "$.userId"));
  }

  private void report(String subject, double lat, double lon, Instant recordedAt) throws Exception {
    String json =
        "{\"lat\":%s,\"lon\":%s,\"accuracyM\":12.5,\"recordedAt\":\"%s\"}"
            .formatted(lat, lon, recordedAt);
    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, bearer(subject))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
        .andExpect(status().isNoContent());
  }

  private int historyRows(UUID user) {
    return jdbc.queryForObject(
        "select count(*) from locations where user_id = ?", Integer.class, user);
  }

  @Test
  void aFixWritesTheLatestPositionToRedisWithATenMinuteTtlAndAHistoryRow() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    UUID user = newUser(subject);
    Instant at = CLOCK.instant().minusSeconds(3);

    report(subject, 44.4268, 26.1025, at);

    String key = "pos:" + user;
    assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 600L);
    assertThat(redis.opsForValue().get(key))
        .contains("\"lat\":44.4268", "\"lon\":26.1025", "\"accuracyM\":12.5", at.toString());
    assertThat(service.latestPosition(user))
        .contains(new LatestPosition(44.4268, 26.1025, 12.5f, at));
    assertThat(historyRows(user)).isEqualTo(1);
    // The point is stored as longitude, latitude.
    assertThat(
            jdbc.queryForObject(
                "select ST_X(position::geometry) || ',' || ST_Y(position::geometry)"
                    + " from locations where user_id = ?",
                String.class,
                user))
        .isEqualTo("26.1025,44.4268");
  }

  @Test
  void twoFixesWithinAMinuteGiveOneHistoryRowAndOneAMinuteLaterAddsASecond() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    UUID user = newUser(subject);

    report(subject, 44.0, 26.0, CLOCK.instant());
    CLOCK.advance(Duration.ofSeconds(30));
    report(subject, 44.1, 26.1, CLOCK.instant());
    assertThat(historyRows(user)).isEqualTo(1);
    // The latest position is still updated.
    assertThat(service.latestPosition(user)).map(LatestPosition::lat).contains(44.1);

    CLOCK.advance(Duration.ofSeconds(31));
    report(subject, 44.2, 26.2, CLOCK.instant());
    assertThat(historyRows(user)).isEqualTo(2);
  }

  @Test
  void aLostMarkerInRedisIsRebuiltFromTheDatabase() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    UUID user = newUser(subject);
    report(subject, 44.0, 26.0, CLOCK.instant());
    redis.delete("pos-hist:" + user);
    CLOCK.advance(Duration.ofSeconds(10));

    report(subject, 44.1, 26.1, CLOCK.instant());

    assertThat(historyRows(user)).isEqualTo(1);
  }

  @Test
  void aWeakAccuracyIsStored() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    UUID user = newUser(subject);

    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, bearer(subject))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":44,\"lon\":26,\"accuracyM\":800}"))
        .andExpect(status().isNoContent());

    assertThat(
            jdbc.queryForObject(
                "select accuracy_m from locations where user_id = ?", Float.class, user))
        .isEqualTo(800f);
  }

  @Test
  void aBurstAboveTwoPerSecondGets429() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    newUser(subject);
    report(subject, 44.0, 26.0, CLOCK.instant());
    report(subject, 44.0, 26.0, CLOCK.instant());

    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, bearer(subject))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":44,\"lon\":26,\"accuracyM\":5}"))
        .andExpect(status().isTooManyRequests());
  }

  @Test
  void deletingAUserDeletesItsLocations() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    UUID user = newUser(subject);
    report(subject, 44.0, 26.0, CLOCK.instant());
    assertThat(historyRows(user)).isEqualTo(1);

    jdbc.update("delete from app_users where id = ?", user);

    assertThat(historyRows(user)).isZero();
  }

  @Test
  void theCleanupDeletesRowsOlderThanThirtyDaysInBatchesAndKeepsNewerOnes() throws Exception {
    UUID user = newUser("user-" + UUID.randomUUID());
    // 5 old rows with a batch size of 2: three statements.
    for (int i = 0; i < 5; i++) {
      insert(user, CLOCK.instant().minus(Duration.ofDays(31)).minusSeconds(i));
    }
    insert(user, CLOCK.instant().minus(Duration.ofDays(29)));
    insert(user, CLOCK.instant());

    int deleted = cleanup.deleteExpired();

    assertThat(deleted).isEqualTo(5);
    assertThat(historyRows(user)).isEqualTo(2);
    assertThat(cleanup.deleteExpired()).isZero();
  }

  @Test
  void theShedLockTableWorksWithTheLockProvider() {
    LockConfiguration config =
        new LockConfiguration(
            Instant.now(), "it-lock-" + UUID.randomUUID(), Duration.ofMinutes(1), Duration.ZERO);

    // The same provider as the scheduled jobs use (they are switched off in the tests).
    LockProvider lockProvider = SchedulingConfig.jdbcLockProvider(dataSource);
    Optional<net.javacrumbs.shedlock.core.SimpleLock> first = lockProvider.lock(config);
    assertThat(first).isPresent();
    // A second instance cannot take the same lock while it is held.
    assertThat(lockProvider.lock(config)).isEmpty();
    first.get().unlock();
    assertThat(lockProvider.lock(config)).isPresent();
  }

  private void insert(UUID user, Instant recordedAt) {
    jdbc.update(
        "insert into locations (user_id, position, accuracy_m, recorded_at)"
            + " values (?, ST_SetSRID(ST_MakePoint(26, 44), 4326)::geography, 10, ?)",
        user,
        Timestamp.from(recordedAt));
  }
}
