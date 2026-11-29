package ro.upb.traveler.tourist.features;

import java.time.Instant;

/**
 * One row of {@code feature_flags}.
 *
 * @param reason why the feature is off, or null; starts with {@code manual:} when an administrator
 *     set the flag (the health monitor never changes such a flag)
 */
public record FeatureFlag(String key, boolean enabled, String reason, Instant updatedAt) {

  /** Prefix of the reason of a flag that an administrator set by hand. */
  public static final String MANUAL_PREFIX = "manual:";

  public boolean isManual() {
    return reason != null && reason.startsWith(MANUAL_PREFIX);
  }
}
