package ro.upb.traveler.tourist.account;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Retention of the data protection features (US-10).
 *
 * @param deletionGracePeriod how long an account stays (deactivated) after DELETE /me before the
 *     erasure job deletes it; less than 30 days, because the data must be gone within 30 days
 *     (AC-43)
 * @param exportRetention how long a finished data export can be downloaded (7 days, AC-44)
 */
@ConfigurationProperties("traveler.account")
public record AccountProperties(
    @DefaultValue("7d") Duration deletionGracePeriod,
    @DefaultValue("7d") Duration exportRetention) {

  /** The longest time after which an account must be gone. */
  static final Duration LEGAL_LIMIT = Duration.ofDays(30);

  public AccountProperties {
    if (deletionGracePeriod.isNegative() || deletionGracePeriod.compareTo(LEGAL_LIMIT) >= 0) {
      throw new IllegalArgumentException(
          "traveler.account.deletion-grace-period must be at least 0 and less than 30 days");
    }
    if (exportRetention.isNegative() || exportRetention.isZero()) {
      throw new IllegalArgumentException("traveler.account.export-retention must be positive");
    }
  }
}
