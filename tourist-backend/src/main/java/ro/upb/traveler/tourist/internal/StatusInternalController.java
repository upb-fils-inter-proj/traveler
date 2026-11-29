package ro.upb.traveler.tourist.internal;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internalapi.StatusApi;
import ro.upb.traveler.tourist.internalapi.model.ServiceStatus;

/** GET /internal/v1/status of api/tourist-internal-api.yaml. */
@RestController
public class StatusInternalController implements StatusApi {

  @Override
  public ResponseEntity<ServiceStatus> getStatus() {
    return ResponseEntity.ok(
        new ServiceStatus().service("tourist-backend").status(ServiceStatus.StatusEnum.UP));
  }
}
