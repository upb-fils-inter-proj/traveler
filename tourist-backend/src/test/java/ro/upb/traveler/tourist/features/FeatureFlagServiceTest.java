package ro.upb.traveler.tourist.features;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FeatureFlagServiceTest {

  private static final Instant START = Instant.parse("2026-12-20T10:00:00Z");

  /** A clock that only moves when the test says so. */
  private static final class TestClock extends Clock {
    private Instant now = START;

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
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
        .containsExactly("checkin", "routes", "marketplace", "vouchers", "profile", "alerts");
    assertThat(service.flags()).allMatch(FeatureFlag::enabled);
    assertThat(service.flags()).allMatch(flag -> flag.reason() == null);
    assertThat(service.updatedAt()).isEqualTo(START);
  }

  @Test
  void aRowSwitchesItsFeatureOffAndMovesUpdatedAt() {
    Instant changed = START.plusSeconds(30);
    table.at(changed);
    table.with("profile", false, "unavailable: sms provider");

    assertThat(service.isEnabled(Feature.PROFILE)).isFalse();
    assertThat(service.isEnabled(Feature.CHECKIN)).isTrue();
    assertThat(service.updatedAt()).isEqualTo(changed);
  }

  @Test
  void aKeyThatIsNotAFeatureIsIgnored() {
    table.with("photos", false, "unavailable: object storage");

    assertThat(service.flags()).hasSize(6).allMatch(FeatureFlag::enabled);
  }

  @Test
  void theTableIsReadAgainOnlyWhenTheCopyIsOlderThanTheTtl() {
    service.flags();
    service.flags();
    service.isEnabled(Feature.ROUTES);
    assertThat(table.reads()).isEqualTo(1);

    table.with("routes", false, "unavailable: x");
    clock.advance(Duration.ofSeconds(2));
    assertThat(service.isEnabled(Feature.ROUTES)).isTrue();

    clock.advance(Duration.ofSeconds(2));
    assertThat(service.isEnabled(Feature.ROUTES)).isFalse();
    assertThat(table.reads()).isEqualTo(2);
  }

  @Test
  void everyFeatureIsOffWhileTheDatabaseCannotBeRead() {
    service.flags();
    table.breakDatabase(true);
    clock.advance(Duration.ofSeconds(4));

    assertThat(service.flags())
        .hasSize(6)
        .allMatch(
            flag -> !flag.enabled() && FeatureFlagService.DATABASE_REASON.equals(flag.reason()));

    // And they come back by themselves.
    table.breakDatabase(false);
    clock.advance(Duration.ofSeconds(4));
    assertThat(service.flags()).allMatch(FeatureFlag::enabled);
  }

  @Test
  void applyingAutomaticFlagsWritesOnlyWhatChangesAndSkipsManualOnes() {
    table.with("alerts", false, "manual: maintenance");

    List<String> first =
        service.applyAutomatic(
            Map.of(Feature.PROFILE, "unavailable: sms provider", Feature.ALERTS, "unavailable: x"));
    assertThat(first).containsExactly("profile");
    assertThat(table.row("profile").enabled()).isFalse();
    assertThat(table.row("alerts").reason()).isEqualTo("manual: maintenance");
    // Nothing else got a row: a feature that is on and has no row stays without one.
    assertThat(table.row("checkin")).isNull();

    assertThat(service.applyAutomatic(Map.of(Feature.PROFILE, "unavailable: sms provider")))
        .isEmpty();
    assertThat(service.applyAutomatic(Map.of())).containsExactly("profile");
    assertThat(table.row("profile").enabled()).isTrue();
    assertThat(table.row("profile").reason()).isNull();
  }

  @Test
  void aChangeIsVisibleAtOnceToTheInstanceThatMadeIt() {
    assertThat(service.isEnabled(Feature.PROFILE)).isTrue();

    service.applyAutomatic(Map.of(Feature.PROFILE, "unavailable: sms provider"));

    assertThat(service.isEnabled(Feature.PROFILE)).isFalse();
  }
}
