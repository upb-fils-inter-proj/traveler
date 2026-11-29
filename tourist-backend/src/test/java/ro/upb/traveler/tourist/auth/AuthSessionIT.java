package ro.upb.traveler.tourist.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** /auth/session, /auth/logout and the account filter against PostgreSQL and Redis. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AuthSessionIT {

  private static final TestTokens TOKENS = new TestTokens();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }

    @RestController
    static class ProbeController {
      @GetMapping("/probe")
      String probe(CurrentUser user) {
        return user.id() + ":" + user.status().value();
      }
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;

  private String bearerFor(String subject) {
    return "Bearer " + TOKENS.token(subject);
  }

  private String session(String subject) throws Exception {
    return mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  @Test
  void firstLoginCreatesAProfilePendingAccountAndSecondLoginReturnsTheSameId() throws Exception {
    String subject = "user-" + UUID.randomUUID();

    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("profile_pending"))
        .andExpect(jsonPath("$.profileComplete").value(false));
    String id =
        jdbc.queryForObject(
            "select id::text from app_users where oidc_issuer = ? and oidc_subject = ?",
            String.class,
            TestTokens.ISSUER,
            subject);
    jdbc.update("update app_users set last_login_at = now() - interval '2 hours'");

    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(id));

    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where oidc_subject = ?", Integer.class, subject))
        .isEqualTo(1);
    // The login two hours ago is older than an hour, so it was refreshed.
    assertThat(
            jdbc.queryForObject(
                "select last_login_at > now() - interval '1 minute' from app_users where id = ?::uuid",
                Boolean.class,
                id))
        .isTrue();
  }

  @Test
  void lastLoginIsNotUpdatedMoreThanOncePerHour() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    session(subject);
    jdbc.update(
        "update app_users set last_login_at = now() - interval '5 minutes' where oidc_subject = ?",
        subject);

    session(subject);

    assertThat(
            jdbc.queryForObject(
                "select last_login_at < now() - interval '4 minutes' from app_users"
                    + " where oidc_subject = ?",
                Boolean.class,
                subject))
        .isTrue();
  }

  @Test
  void aUserWithAProfileIsComplete() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    session(subject);
    jdbc.update("update app_users set status = 'active' where oidc_subject = ?", subject);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at)
        select id, 'Ana', 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now()
        from app_users where oidc_subject = ?
        """,
        subject);

    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"))
        .andExpect(jsonPath("$.profileComplete").value(true));
  }

  @Test
  void aDeactivatedAccountCannotStartASession() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    session(subject);
    jdbc.update("update app_users set status = 'deactivated' where oidc_subject = ?", subject);

    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.detail").exists());
  }

  @Test
  void anAccountThatNeverStartedASessionGets403() throws Exception {
    mvc.perform(
            get("/probe")
                .header(HttpHeaders.AUTHORIZATION, bearerFor("never-" + UUID.randomUUID())))
        .andExpect(status().isForbidden())
        .andExpect(
            jsonPath("$.detail")
                .value("No session for this account. Call POST /auth/session first."));
  }

  @Test
  void theFilterCachesTheStatusInRedisForSixtySecondsAndLogoutEvictsIt() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    String id = com.jayway.jsonpath.JsonPath.read(session(subject), "$.userId");
    String key = "user-status:" + id;

    // Starting the session filled the cache.
    assertThat(redis.opsForValue().get(key)).isEqualTo("profile_pending");
    assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 60L);

    // The status changed in the database, but the cached value is still served.
    jdbc.update("update app_users set status = 'deactivated' where oidc_subject = ?", subject);
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk());

    mvc.perform(post("/auth/logout").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isNoContent());
    assertThat(redis.hasKey(key)).isFalse();

    // After the eviction the database is read again.
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isForbidden());
  }

  @Test
  void theFilterFillsTheCacheOnAMiss() throws Exception {
    String subject = "user-" + UUID.randomUUID();
    String id = com.jayway.jsonpath.JsonPath.read(session(subject), "$.userId");
    redis.delete("user-status:" + id);
    redis.delete(UserStatusCache.identityKey(TestTokens.ISSUER, subject));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearerFor(subject)))
        .andExpect(status().isOk());

    assertThat(redis.opsForValue().get("user-status:" + id)).isEqualTo("profile_pending");
  }

  @Test
  void logoutOfAnUnknownAccountIsStill204() throws Exception {
    mvc.perform(post("/auth/logout").header(HttpHeaders.AUTHORIZATION, bearerFor("unknown")))
        .andExpect(status().isNoContent());
  }
}
