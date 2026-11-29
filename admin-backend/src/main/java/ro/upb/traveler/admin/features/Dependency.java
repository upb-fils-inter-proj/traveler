package ro.upb.traveler.admin.features;

import java.util.EnumSet;
import java.util.Set;
import ro.upb.traveler.admin.resilience.Breakers;

/**
 * What the health monitor watches, and which features go off when it fails. This is the one place
 * that decides; the table in the README repeats it.
 *
 * <pre>
 * dependency        watched through                           features off
 * tourist backend   status call + touristBackend breaker      scanner, danger, users
 * authentik         admin API call + authentik breaker        staff
 * object storage    bucket check + objectStorage breaker      photos
 * database          flags cannot be read                      all (see FeatureFlagService)
 * </pre>
 */
public enum Dependency {
  TOURIST_BACKEND(
      "tourist backend", Breakers.TOURIST_BACKEND, Feature.SCANNER, Feature.DANGER, Feature.USERS),
  AUTHENTIK("authentik", Breakers.AUTHENTIK, Feature.STAFF),
  OBJECT_STORAGE("object storage", Breakers.OBJECT_STORAGE, Feature.PHOTOS),
  /** Not watched by the monitor (it needs the database to run): see {@link FeatureFlagService}. */
  DATABASE("database", null, Feature.values());

  private final String label;
  private final String breaker;
  private final Set<Feature> disables;

  Dependency(String label, String breaker, Feature... disables) {
    this.label = label;
    this.breaker = breaker;
    this.disables = EnumSet.of(disables[0], disables);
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
