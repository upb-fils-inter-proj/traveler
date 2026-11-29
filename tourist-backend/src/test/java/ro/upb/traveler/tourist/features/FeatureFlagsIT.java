package ro.upb.traveler.tourist.features;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** The feature_flags table on PostgreSQL: the upsert and the rule for flags set by hand. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = "traveler.scheduling.enabled=false")
@Testcontainers
class FeatureFlagsIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Autowired private FeatureFlagRepository repository;
  @Autowired private FeatureFlagService service;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void emptyTable() {
    jdbc.update("delete from feature_flags");
  }

  @Test
  void aFlagIsInsertedAndThenUpdated() {
    assertThat(repository.saveAutomatic("profile", false, "unavailable: sms provider")).isTrue();
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(
            flag -> {
              assertThat(flag.key()).isEqualTo("profile");
              assertThat(flag.enabled()).isFalse();
              assertThat(flag.reason()).isEqualTo("unavailable: sms provider");
              assertThat(flag.updatedAt()).isNotNull();
            });

    assertThat(repository.saveAutomatic("profile", true, null)).isTrue();
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(
            flag -> {
              assertThat(flag.enabled()).isTrue();
              assertThat(flag.reason()).isNull();
            });
  }

  @Test
  void aFlagSetByHandIsNotOverwritten() {
    jdbc.update(
        "insert into feature_flags (key, enabled, reason) values ('alerts', false, 'manual: planned work')");

    assertThat(repository.saveAutomatic("alerts", true, null)).isFalse();
    assertThat(service.applyAutomatic(Map.of())).isEmpty();

    assertThat(repository.findAll())
        .singleElement()
        .satisfies(
            flag -> {
              assertThat(flag.enabled()).isFalse();
              assertThat(flag.reason()).isEqualTo("manual: planned work");
              assertThat(flag.isManual()).isTrue();
            });
  }

  @Test
  void theServiceReadsTheTableAndTheAutomaticFlagsGoOffAndOn() {
    service.applyAutomatic(Map.of(Feature.PROFILE, "unavailable: sms provider"));
    assertThat(service.isEnabled(Feature.PROFILE)).isFalse();
    assertThat(service.isEnabled(Feature.CHECKIN)).isTrue();

    service.applyAutomatic(Map.of());
    assertThat(service.isEnabled(Feature.PROFILE)).isTrue();
  }
}
