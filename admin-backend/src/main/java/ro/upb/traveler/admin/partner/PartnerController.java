package ro.upb.traveler.admin.partner;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * Partner stores. Only Traveler Administration may use these endpoints; the rule is in the access
 * table of {@code SecurityConfig}.
 */
@RestController
@RequestMapping("/admin/partners")
class PartnerController {

  private final PartnerService service;

  PartnerController(PartnerService service) {
    this.service = service;
  }

  @GetMapping
  PartnerResponse.Page list(@RequestParam(defaultValue = "false") boolean includeDeactivated) {
    return new PartnerResponse.Page(service.list(includeDeactivated));
  }

  @GetMapping("/{id}")
  PartnerResponse get(@PathVariable UUID id) {
    return service.get(id);
  }

  @PostMapping
  ResponseEntity<PartnerResponse.Onboarded> onboard(
      @Valid @RequestBody PartnerOnboardingInput input, StaffAuthentication auth) {
    PartnerResponse.Onboarded onboarded = service.onboard(input, auth.getStaff());
    return ResponseEntity.created(URI.create("/admin/partners/" + onboarded.partner().id()))
        .body(onboarded);
  }

  @PutMapping("/{id}")
  PartnerResponse update(
      @PathVariable UUID id, @Valid @RequestBody PartnerInput input, StaffAuthentication auth) {
    return service.update(id, input, auth.getStaff());
  }

  @PutMapping("/{id}/status")
  PartnerResponse changeStatus(
      @PathVariable UUID id,
      @Valid @RequestBody PartnerStatusInput input,
      StaffAuthentication auth) {
    return service.changeStatus(id, input.status(), auth.getStaff());
  }

  @ExceptionHandler(AuthentikException.class)
  ResponseEntity<ProblemDetail> identityProviderFailed(AuthentikException ex) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_GATEWAY, "The identity provider did not answer");
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
