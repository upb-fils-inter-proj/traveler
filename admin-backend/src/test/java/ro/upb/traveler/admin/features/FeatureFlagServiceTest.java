package ro.upb.traveler.admin.features;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.admin.testsupport.InMemoryFeatureFlags;

class FeatureFlagServiceTest {

  private static final Instant START = Instant.parse("2026-12-20T10:00:00Z");

  /** A clock that only moves when the test says so. */
  private static final class TestClock extends Clock {
    private Instant now = START;

    void advance(Duration by) {
      now = now.plus(by);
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

  private final InMemoryFeatureFlags table = new InMemoryFeatureFlags();
  private final TestClock clock = new TestClock();
  private final FeatureFlagService service =
      new FeatureFlagService(table, clock, Duration.ofSeconds(3));

  @Test
  void everyFeatureIsOnWhenTheTableIsEmpty() {
    assertThat(service.flags())
        .extracting(FeatureFlag::key)
        .containsExactly("scanner", "danger", "users", "staff", "photos");
    assertThat(service.flags()).allMatch(FeatureFlag::enabled);
  }

  @Test
  void theTableIsReadAgainOnlyWhenTheCopyIsOlderThanTheTtl() {
    service.flags();
    service.flags();
    assertThat(table.reads()).isEqualTo(1);

    table.with("staff", false, "unavailable: authentik");
    clock.advance(Duration.ofSeconds(2));
    assertThat(service.isEnabled(Feature.STAFF)).isTrue();

    clock.advance(Duration.ofSeconds(2));
    assertThat(service.isEnabled(Feature.STAFF)).isFalse();
  }

  @Test
  void everyFeatureIsOffWhileTheDatabaseCannotBeRead() {
    service.flags();
    table.breakDatabase(true);
    clock.advance(Duration.ofSeconds(4));

    assertThat(service.flags())
        .hasSize(5)
        .allMatch(
            flag -> !flag.enabled() && FeatureFlagService.DATABASE_REASON.equals(flag.reason()));

    table.breakDatabase(false);
    clock.advance(Duration.ofSeconds(4));
    assertThat(service.flags()).allMatch(FeatureFlag::enabled);
  }

  @Test
  void automaticFlagsSkipManualOnesAndWriteOnlyChanges() {
    table.with("photos", false, "manual: bucket migration");

    List<String> first =
        service.applyAutomatic(
            Map.of(Feature.STAFF, "unavailable: authentik", Feature.PHOTOS, "unavailable: x"));

    assertThat(first).containsExactly("staff");
    assertThat(table.row("photos").reason()).isEqualTo("manual: bucket migration");
    assertThat(service.applyAutomatic(Map.of(Feature.STAFF, "unavailable: authentik"))).isEmpty();
    assertThat(service.applyAutomatic(Map.of())).containsExactly("staff");
  }

  @Test
  void aFlagSetByHandHasAManualReasonAndIsReleasedByDeletingIt() {
    service.setManual(Feature.SCANNER, false, "  planned work  ");

    assertThat(table.row("scanner").reason()).isEqualTo("manual: planned work");
    assertThat(service.isEnabled(Feature.SCANNER)).isFalse();

    service.setManual(Feature.SCANNER, true, null);
    assertThat(table.row("scanner").reason()).isEqualTo("manual: set by an administrator");

    service.release(Feature.SCANNER);
    assertThat(table.row("scanner")).isNull();
    assertThat(service.isEnabled(Feature.SCANNER)).isTrue();
  }
}
