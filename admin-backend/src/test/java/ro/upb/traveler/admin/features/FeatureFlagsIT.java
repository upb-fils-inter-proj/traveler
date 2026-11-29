package ro.upb.traveler.admin.features;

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
  void anAutomaticFlagIsInsertedThenUpdated() {
    assertThat(repository.saveAutomatic("staff", false, "unavailable: authentik")).isTrue();
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(flag -> {
          assertThat(flag.key()).isEqualTo("staff");
          assertThat(flag.enabled()).isFalse();
          assertThat(flag.reason()).isEqualTo("unavailable: authentik");
        });

    assertThat(repository.saveAutomatic("staff", true, null)).isTrue();
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(flag -> assertThat(flag.enabled()).isTrue());
  }

  @Test
  void aFlagSetByHandIsNotOverwrittenByTheMonitorButByAnAdministrator() {
    service.setManual(Feature.SCANNER, false, "partner day");

    assertThat(repository.saveAutomatic("scanner", true, null)).isFalse();
    assertThat(service.applyAutomatic(Map.of())).isEmpty();
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(flag -> {
          assertThat(flag.enabled()).isFalse();
          assertThat(flag.reason()).isEqualTo("manual: partner day");
        });

    repository.saveManual("scanner", true, "manual: back");
    assertThat(repository.findAll())
        .singleElement()
        .satisfies(flag -> assertThat(flag.enabled()).isTrue());
  }

  @Test
  void releasingAFlagLeavesItToTheMonitor() {
    service.setManual(Feature.PHOTOS, false, "bucket migration");

    service.release(Feature.PHOTOS);

    assertThat(repository.findAll()).isEmpty();
    assertThat(service.isEnabled(Feature.PHOTOS)).isTrue();
    assertThat(service.applyAutomatic(Map.of(Feature.PHOTOS, "unavailable: object storage")))
        .containsExactly("photos");
  }
}
