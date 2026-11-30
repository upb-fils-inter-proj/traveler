package ro.upb.traveler.admin.features;

import org.springframework.stereotype.Component;
import ro.upb.traveler.admin.authentik.AuthentikClient;

/** Asks the authentik admin API for one user (through its circuit breaker). */
@Component
class AuthentikProbe implements DependencyProbe {

  private final AuthentikClient authentik;

  AuthentikProbe(AuthentikClient authentik) {
    this.authentik = authentik;
  }

  @Override
  public Dependency dependency() {
    return Dependency.AUTHENTIK;
  }

  @Override
  public void check() {
    authentik.ping();
  }
}
