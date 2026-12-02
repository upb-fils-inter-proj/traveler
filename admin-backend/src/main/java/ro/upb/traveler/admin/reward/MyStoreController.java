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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.partner.PartnerResponse;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * The signed-in account's own store. Partners and partner admins read the store; only partner
 * admins use the reward endpoints (the rule is in {@code SecurityConfig}). No endpoint takes a
 * store id: the store is the one of the signed-in account, and a reward of another store answers
 * 404.
 */
@RestController
@RequestMapping("/admin/my-store")
class MyStoreController {

  private final PartnerService partners;
  private final RewardService rewards;

  MyStoreController(PartnerService partners, RewardService rewards) {
    this.partners = partners;
    this.rewards = rewards;
  }

  @GetMapping
  PartnerResponse store(StaffAuthentication auth) {
    return partners.myStore(auth.getStaff());
  }

  @GetMapping("/rewards")
  StoreRewardResponse.Page rewards(StaffAuthentication auth) {
    return new StoreRewardResponse.Page(rewards.myRewards(auth.getStaff()));
  }

  @PostMapping("/rewards")
  ResponseEntity<StoreRewardResponse> create(
      @Valid @RequestBody RewardInput input, StaffAuthentication auth) {
    StoreRewardResponse created = rewards.createForMyStore(input, auth.getStaff());
    return ResponseEntity.created(URI.create("/admin/my-store/rewards/" + created.rewardId()))
        .body(created);
  }

  @PutMapping("/rewards/{rewardId}")
  StoreRewardResponse update(
      @PathVariable UUID rewardId,
      @Valid @RequestBody RewardInput input,
      StaffAuthentication auth) {
    return rewards.updateOfMyStore(rewardId, input, auth.getStaff());
  }

  /** Deactivates the reward, with a reason; issued vouchers stay valid. */
  @PostMapping("/rewards/{rewardId}/removal")
  StoreRewardResponse remove(
      @PathVariable UUID rewardId,
      @Valid @RequestBody RemovalInput input,
      StaffAuthentication auth) {
    return rewards.deactivateInMyStore(rewardId, input.reason(), auth.getStaff());
  }
}
