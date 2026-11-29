package ro.upb.traveler.tourist;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.tourist.resilience.Breakers;

/** The circuit breaker settings of application.yml and how the breakers show in the health. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.autoconfigure.exclude="
          + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
          + "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration",
      "traveler.scheduling.enabled=false"
    })
class ResilienceConfigTest {

  @Autowired private CircuitBreakerRegistry registry;
  @Autowired private TestRestTemplate rest;
  @MockitoBean private JdbcClient jdbcClient;
  @MockitoBean private TransactionOperations transactionOperations;

  @AfterEach
  void closeBreakers() {
    registry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
  }

  @Test
  void everyDependencyHasABreakerWith30SecondsOpenAndHalfOpenTrialCalls() {
    for (String name :
        new String[] {Breakers.ADMIN_BACKEND, Breakers.OBJECT_STORAGE, Breakers.SMS_PROVIDER}) {
      CircuitBreakerConfig config = registry.circuitBreaker(name).getCircuitBreakerConfig();

      assertThat(config.getSlidingWindowSize()).as(name).isEqualTo(10);
      assertThat(config.getMinimumNumberOfCalls()).as(name).isEqualTo(3);
      assertThat(config.getFailureRateThreshold()).as(name).isEqualTo(50f);
      assertThat(config.getWaitIntervalFunctionInOpenState().apply(1))
          .as(name)
          .isEqualTo(Duration.ofSeconds(30).toMillis());
      assertThat(config.getPermittedNumberOfCallsInHalfOpenState()).as(name).isEqualTo(2);
      assertThat(config.isAutomaticTransitionFromOpenToHalfOpenEnabled()).as(name).isTrue();
      assertThat(config.getSlowCallDurationThreshold()).as(name).isGreaterThan(Duration.ZERO);
    }
  }

  @Test
  void theStateOfTheBreakersIsInTheResilienceHealthGroup() {
    ResponseEntity<String> response =
        rest.getForEntity("/actuator/health/resilience", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody())
        .contains("adminBackend", "objectStorage", "smsProvider", "\"state\":\"CLOSED\"");
  }

  @Test
  void anOpenBreakerShowsInTheHealthButDoesNotMakeTheBackendUnhealthy() {
    registry.circuitBreaker(Breakers.ADMIN_BACKEND).transitionToOpenState();

    ResponseEntity<String> group = rest.getForEntity("/actuator/health/resilience", String.class);
    ResponseEntity<String> overall = rest.getForEntity("/actuator/health", String.class);

    assertThat(group.getBody()).contains("\"state\":\"OPEN\"");
    assertThat(overall.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(overall.getBody()).contains("\"status\":\"UP\"");
    // The main answer, which is public, has no details.
    assertThat(overall.getBody()).doesNotContain("adminBackend");
  }
}
