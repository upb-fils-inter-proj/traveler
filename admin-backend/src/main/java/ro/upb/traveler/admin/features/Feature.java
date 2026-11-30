package ro.upb.traveler.admin.features;

import java.util.Arrays;
import java.util.Optional;

/**
 * The parts of the admin web app that can be switched off (rows of {@code feature_flags} of the
 * admin database, keys of {@code GET /admin/features}). A feature without a row is on. The flags of
 * the tourist app are in the tourist database.
 */
public enum Feature {
  /** Voucher validation by partners (needs the tourist backend). */
  SCANNER("scanner"),
  /** Danger flags on attractions (needs the tourist backend). */
  DANGER("danger"),
  /** Search, deactivation and reactivation of app users (needs the tourist backend). */
  USERS("users"),
  /** Staff accounts (needs the authentik admin API). */
  STAFF("staff"),
  /** Attraction photos (needs the object storage). */
  PHOTOS("photos");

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
