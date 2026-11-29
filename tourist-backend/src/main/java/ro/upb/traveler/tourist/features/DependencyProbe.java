package ro.upb.traveler.tourist.features;

/**
 * An active check of one dependency, run by the health monitor every few seconds. Calls that go
 * through a circuit breaker feed it, so an open breaker also fails the probe at once (no
 * connection), and the first probe after the open state ends is the half-open trial.
 */
public interface DependencyProbe {

  Dependency dependency();

  /** Returns when the dependency answers; throws when it does not. */
  void check();
}
