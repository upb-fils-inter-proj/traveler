package ro.upb.traveler.tourist.features;

import java.util.EnumSet;
import java.util.Set;
import ro.upb.traveler.tourist.resilience.Breakers;

/**
 * What the health monitor watches, and which features go off when it fails. This is the one place
 * that decides; the table in the README repeats it.
 *
 * <pre>
 * dependency        watched through                       features off      why
 * admin backend     status call + adminBackend breaker    none              catalogue and rewards are served from their last copy
 * redis             ping                                  none              falls back to the database
 * object storage    bucket check + objectStorage breaker  none              only the photo endpoint answers 503 (no "photos" key)
 * sms provider      smsProvider breaker                   profile           no code can be sent, the profile cannot be saved
 * push provider     (not watched)                         none              alerts are polled, push is a bonus
 * database          flags cannot be read                  all               see FeatureFlagService; the backend is unhealthy then anyway
 * </pre>
 */
public enum Dependency {
  ADMIN_BACKEND("admin backend", Breakers.ADMIN_BACKEND),
  REDIS("redis", null),
  OBJECT_STORAGE("object storage", Breakers.OBJECT_STORAGE),
  SMS_PROVIDER("sms provider", Breakers.SMS_PROVIDER, Feature.PROFILE),
  PUSH_PROVIDER("push provider", null),
  /** Not watched by the monitor (it needs the database to run): see {@link FeatureFlagService}. */
  DATABASE("database", null, Feature.values());

  private final String label;
  private final String breaker;
  private final Set<Feature> disables;

  Dependency(String label, String breaker, Feature... disables) {
    this.label = label;
    this.breaker = breaker;
    this.disables =
        disables.length == 0 ? EnumSet.noneOf(Feature.class) : EnumSet.of(disables[0], disables);
  }

  public String label() {
    return label;
  }

  /** Name of the circuit breaker of this dependency, or null. */
  public String breaker() {
    return breaker;
  }

  /** The features that are switched off while this dependency is down. */
  public Set<Feature> disables() {
    return disables;
  }
}
