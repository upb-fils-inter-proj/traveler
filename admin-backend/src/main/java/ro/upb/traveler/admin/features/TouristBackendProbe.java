package ro.upb.traveler.admin.features;

import org.springframework.stereotype.Component;
import ro.upb.traveler.admin.touristclient.api.StatusApi;

/** Calls {@code GET /internal/v1/status} of the tourist backend (through its circuit breaker). */
@Component
class TouristBackendProbe implements DependencyProbe {

  private final StatusApi status;

  TouristBackendProbe(StatusApi status) {
    this.status = status;
  }

  @Override
  public Dependency dependency() {
    return Dependency.TOURIST_BACKEND;
  }

  @Override
  public void check() {
    status.getStatus();
  }
}
