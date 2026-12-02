package ro.upb.traveler.admin.staff;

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
import ro.upb.traveler.admin.features.Feature;
import ro.upb.traveler.admin.features.RequiresFeature;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * Staff accounts and roles. Only Traveler Administration may use these endpoints; the rule is in
 * the access table of {@code SecurityConfig}.
 */
@RestController
@RequestMapping("/admin/staff")
class StaffController {

  private final StaffAccountService service;

  StaffController(StaffAccountService service) {
    this.service = service;
  }

  @GetMapping
  StaffAccountResponse.Page list(@RequestParam(defaultValue = "false") boolean includeDeactivated) {
    return new StaffAccountResponse.Page(service.list(includeDeactivated));
  }

  @GetMapping("/{id}")
  StaffAccountResponse get(@PathVariable UUID id) {
    return service.get(id);
  }

  @RequiresFeature(Feature.STAFF)
  @PostMapping
  ResponseEntity<StaffAccountResponse.Created> create(
      @Valid @RequestBody CreateStaffInput input, StaffAuthentication auth) {
    StaffAccountResponse.Created created = service.create(input, auth.getStaff());
    return ResponseEntity.created(URI.create("/admin/staff/" + created.account().id()))
        .body(created);
  }

  @RequiresFeature(Feature.STAFF)
  @PutMapping("/{id}/role")
  StaffAccountResponse changeRole(
      @PathVariable UUID id, @Valid @RequestBody RoleInput input, StaffAuthentication auth) {
    return service.changeRole(id, input.role(), input.partnerId(), auth.getStaff());
  }

  @RequiresFeature(Feature.STAFF)
  @PutMapping("/{id}/status")
  StaffAccountResponse changeStatus(
      @PathVariable UUID id, @Valid @RequestBody StatusInput input, StaffAuthentication auth) {
    return service.changeStatus(id, input.status(), auth.getStaff());
  }

  @RequiresFeature(Feature.STAFF)
  @PostMapping("/{id}/setup-link")
  StaffAccountResponse.SetupLink newSetupLink(@PathVariable UUID id, StaffAuthentication auth) {
    return new StaffAccountResponse.SetupLink(service.newSetupLink(id, auth.getStaff()));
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
