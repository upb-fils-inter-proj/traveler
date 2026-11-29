package ro.upb.traveler.admin.reward;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * Rewards, their assignments and the removal history. Only Traveler Administration may use these
 * endpoints; the rule is in the access table of {@code SecurityConfig}.
 */
@RestController
class RewardController {

  private final RewardService service;

  RewardController(RewardService service) {
    this.service = service;
  }

  @GetMapping("/admin/rewards")
  RewardResponse.Page list(@RequestParam(defaultValue = "false") boolean includeDeactivated) {
    return new RewardResponse.Page(service.list(includeDeactivated));
  }

  @GetMapping("/admin/rewards/{id}")
  RewardResponse get(@PathVariable UUID id) {
    return service.get(id);
  }

  @PostMapping("/admin/rewards")
  ResponseEntity<RewardResponse> create(
      @Valid @RequestBody CreateRewardInput input, StaffAuthentication auth) {
    RewardResponse created = service.create(input, auth.getStaff());
    return ResponseEntity.created(URI.create("/admin/rewards/" + created.id())).body(created);
  }

  @PutMapping("/admin/rewards/{id}")
  RewardResponse update(
      @PathVariable UUID id, @Valid @RequestBody RewardInput input, StaffAuthentication auth) {
    return service.update(id, input, auth.getStaff());
  }

  @PutMapping("/admin/rewards/{id}/status")
  RewardResponse changeStatus(
      @PathVariable UUID id,
      @Valid @RequestBody RewardStatusInput input,
      StaffAuthentication auth) {
    return service.changeStatus(id, input.status(), auth.getStaff());
  }

  @PostMapping("/admin/rewards/{id}/assignments")
  RewardResponse assign(
      @PathVariable UUID id, @Valid @RequestBody AssignmentsInput input, StaffAuthentication auth) {
    return service.assign(id, input.partnerIds(), auth.getStaff());
  }

  @PostMapping("/admin/rewards/{id}/assignments/{partnerId}/removal")
  RewardResponse removeFromStore(
      @PathVariable UUID id,
      @PathVariable UUID partnerId,
      @Valid @RequestBody RemovalInput input,
      StaffAuthentication auth) {
    return service.removeFromStore(id, partnerId, input.reason(), auth.getStaff());
  }

  @GetMapping("/admin/reward-removals")
  RemovalResponse.Page removals(
      @RequestParam(required = false) UUID partnerId,
      @RequestParam(required = false) UUID rewardId) {
    return new RemovalResponse.Page(service.removals(partnerId, rewardId));
  }
}
