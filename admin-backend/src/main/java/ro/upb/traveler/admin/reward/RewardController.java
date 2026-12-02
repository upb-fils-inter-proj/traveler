package ro.upb.traveler.admin.reward;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only view of every reward and of the removal history, for Traveler Administration (the rule
 * is in the access table of {@code SecurityConfig}). There is no write endpoint: a reward is
 * created, edited and deactivated by its own store, see {@code MyStoreController}.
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

  @GetMapping("/admin/reward-removals")
  RemovalResponse.Page removals(
      @RequestParam(required = false) UUID partnerId,
      @RequestParam(required = false) UUID rewardId) {
    return new RemovalResponse.Page(service.removals(partnerId, rewardId));
  }
}
