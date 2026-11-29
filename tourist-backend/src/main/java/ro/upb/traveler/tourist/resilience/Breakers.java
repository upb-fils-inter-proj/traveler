package ro.upb.traveler.tourist.resilience;

/**
 * Names of the circuit breakers. The settings of each one are under {@code
 * resilience4j.circuitbreaker.instances} in application.yml, and the health monitor reads their
 * state (see {@code Dependency}).
 */
public final class Breakers {

  /** Calls to the admin backend: catalogue, rewards, events, status. */
  public static final String ADMIN_BACKEND = "adminBackend";

  /** Reads from the object storage (photos). */
  public static final String OBJECT_STORAGE = "objectStorage";

  /** Calls to the SMS provider (phone verification). */
  public static final String SMS_PROVIDER = "smsProvider";

  private Breakers() {}
}
