package ro.upb.traveler.admin.tourist;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.features.Feature;
import ro.upb.traveler.admin.features.RequiresFeature;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * Tourist accounts: search and deactivate or reactivate. Only Traveler Administration may use these
 * endpoints; the rule is in the access table of {@code SecurityConfig}. The account itself is
 * managed by the tourist backend, so a 502 means that it did not answer.
 */
@RestController
@RequestMapping("/admin/tourists")
@RequiresFeature(Feature.USERS)
class TouristController {

  private final TouristService service;

  TouristController(TouristService service) {
    this.service = service;
  }

  /** Part of the first name, the last name or the id; newest accounts first. */
  @GetMapping
  TouristResponse.Page list(
      @RequestParam(required = false) @Size(max = 100) String query,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    return service.list(query, page, size);
  }

  @PostMapping("/{id}/deactivate")
  TouristResponse deactivate(@PathVariable UUID id, StaffAuthentication auth) {
    return service.deactivate(id, auth.getStaff());
  }

  @PostMapping("/{id}/reactivate")
  TouristResponse reactivate(@PathVariable UUID id, StaffAuthentication auth) {
    return service.reactivate(id, auth.getStaff());
  }
}
