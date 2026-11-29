package ro.upb.traveler.tourist.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.UUID;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.TestTokens;

/**
 * Redis is not running (nothing listens on its port, no Redis container): the endpoint still
 * answers 204 and the history row is written.
 */
@SpringBootTest(properties = {"spring.data.redis.host=localhost", "spring.data.redis.port=1"})
@AutoConfigureMockMvc
@Testcontainers
class LocationRedisDownIT {

  private static final TestTokens TOKENS = new TestTokens();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void historyIsStillRecordedWhenRedisIsDown() throws Exception {
    String auth = "Bearer " + TOKENS.token("user-" + UUID.randomUUID());
    String session =
        mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID user = UUID.fromString(JsonPath.read(session, "$.userId"));

    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"lat\":44.4,\"lon\":26.1,\"accuracyM\":10,\"recordedAt\":\""
                        + Instant.now()
                        + "\"}"))
        .andExpect(status().isNoContent());

    assertThat(
            jdbc.queryForObject(
                "select count(*) from locations where user_id = ?", Integer.class, user))
        .isEqualTo(1);
  }
}
