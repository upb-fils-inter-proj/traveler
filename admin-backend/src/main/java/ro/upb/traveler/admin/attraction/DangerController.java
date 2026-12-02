package ro.upb.traveler.admin.attraction;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.features.Feature;
import ro.upb.traveler.admin.features.RequiresFeature;
import ro.upb.traveler.admin.security.StaffAuthentication;

/** Danger flags for City Administrators and Traveler Administration. */
@RestController
@RequestMapping("/admin/attractions")
@RequiresFeature(Feature.DANGER)
class DangerController {

  private final DangerService service;

  DangerController(DangerService service) {
    this.service = service;
  }

  /** 200 with the attraction and the {@code propagation}; 409 when the attraction is removed. */
  @PutMapping("/{id}/danger")
  DangerResponse flag(
      @PathVariable UUID id, @Valid @RequestBody DangerInput input, StaffAuthentication auth) {
    return service.apply(id, input, auth.getStaff());
  }
}
