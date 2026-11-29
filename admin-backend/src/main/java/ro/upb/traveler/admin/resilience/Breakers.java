package ro.upb.traveler.admin.resilience;

/**
 * Names of the circuit breakers. The settings of each one are under {@code
 * resilience4j.circuitbreaker.instances} in application.yml, and the health monitor reads their
 * state (see {@code Dependency}).
 */
public final class Breakers {

  /** Calls to the internal API of the tourist backend (danger flags, vouchers, app users). */
  public static final String TOURIST_BACKEND = "touristBackend";

  /** Calls to the authentik admin API (staff accounts). */
  public static final String AUTHENTIK = "authentik";

  /** Calls to the object storage (photos). */
  public static final String OBJECT_STORAGE = "objectStorage";

  private Breakers() {}
}
