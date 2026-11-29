package ro.upb.traveler.tourist.features;

import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;

/** Calls {@code GET /internal/v1/status} of the admin backend (through its circuit breaker). */
@Component
class AdminBackendProbe implements DependencyProbe {

  private final InternalApi admin;

  AdminBackendProbe(InternalApi admin) {
    this.admin = admin;
  }

  @Override
  public Dependency dependency() {
    return Dependency.ADMIN_BACKEND;
  }

  @Override
  public void check() {
    admin.getStatus();
  }
}
