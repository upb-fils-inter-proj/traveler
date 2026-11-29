package ro.upb.traveler.tourist;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.tourist.auth.InternalJwtDecoder;
import ro.upb.traveler.tourist.auth.ServiceTokens;
import ro.upb.traveler.tourist.auth.TestTokens;

/** Runs without a database: the datasource and Flyway are covered by FlywayMigrationIT. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.autoconfigure.exclude="
          + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
          + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration",
      // The scheduled jobs and their ShedLock provider need the database.
      "traveler.scheduling.enabled=false"
    })
@Import(HealthAndOpenApiTest.ServiceKeys.class)
class HealthAndOpenApiTest {

  private static final ServiceTokens SERVICE = new ServiceTokens();

  @TestConfiguration
  static class ServiceKeys {
    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }
  }

  @Autowired private TestRestTemplate rest;

  // Without a datasource there is no JdbcClient for the account repository.
  @MockitoBean private JdbcClient jdbcClient;

  // Nor is there a transaction manager for the outbox sender.
  @MockitoBean private TransactionOperations transactionOperations;

  @Test
  void healthEndpointReportsUp() {
    ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).contains("\"status\":\"UP\"");
  }

  @Test
  void openApiDescriptionIsServed() {
    ResponseEntity<String> response = rest.getForEntity("/v3/api-docs", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody())
        .contains("\"openapi\":\"3")
        .contains("\"title\":\"Traveler tourist backend\"");
  }

  @Test
  void swaggerUiIsNotBehindAToken() {
    assertThat(rest.getForEntity("/swagger-ui/index.html", String.class).getStatusCode())
        .isEqualTo(HttpStatus.OK);
  }

  private ResponseEntity<String> internal(String path, String authorization) {
    HttpHeaders headers = new HttpHeaders();
    if (authorization != null) {
      headers.set(HttpHeaders.AUTHORIZATION, authorization);
    }
    return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
  }

  @Test
  void internalPathsNeedAServiceToken() {
    assertThat(internal("/internal/v1/status", null).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    // A user token is not a service token.
    assertThat(
            internal("/internal/v1/status", "Bearer " + new TestTokens().token("user"))
                .getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);

    ResponseEntity<String> ok = internal("/internal/v1/status", SERVICE.bearer());
    assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(ok.getBody()).contains("tourist-backend");
    // Past the security chain an unknown path is a plain 404.
    assertThat(internal("/internal/ping", SERVICE.bearer()).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void otherPathsNeedAToken() {
    ResponseEntity<String> response = rest.getForEntity("/me/profile", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getHeaders().getContentType().toString())
        .startsWith("application/problem+json");
  }
}
