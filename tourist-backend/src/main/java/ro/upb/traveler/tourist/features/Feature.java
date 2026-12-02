package ro.upb.traveler.tourist.features;

import java.util.Arrays;
import java.util.Optional;

/**
 * The features that can be switched off (rows of {@code feature_flags}, keys of {@code GET
 * /features}). A feature without a row is on.
 */
public enum Feature {
  CHECKIN("checkin"),
  ROUTES("routes"),
  MARKETPLACE("marketplace"),
  VOUCHERS("vouchers"),
  PROFILE("profile"),
  ALERTS("alerts");

  /** Code of the 503 answer for a feature that is off, in the guard and wherever a call fails. */
  public static final String UNAVAILABLE_CODE = "FEATURE_UNAVAILABLE";

  private final String key;

  Feature(String key) {
    this.key = key;
  }

  public String key() {
    return key;
  }

  public static Optional<Feature> fromKey(String key) {
    return Arrays.stream(values()).filter(feature -> feature.key.equals(key)).findFirst();
  }
}
