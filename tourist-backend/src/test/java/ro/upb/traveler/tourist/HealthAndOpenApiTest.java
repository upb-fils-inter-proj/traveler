package ro.upb.traveler.tourist;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionOperations;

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
class HealthAndOpenApiTest {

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
  void swaggerUiAndInternalPathsAreNotBehindAToken() {
    assertThat(rest.getForEntity("/swagger-ui/index.html", String.class).getStatusCode())
        .isEqualTo(HttpStatus.OK);
    // No such internal endpoint yet: 404 from Spring MVC, not 401 from the security chain.
    assertThat(rest.getForEntity("/internal/ping", String.class).getStatusCode())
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
