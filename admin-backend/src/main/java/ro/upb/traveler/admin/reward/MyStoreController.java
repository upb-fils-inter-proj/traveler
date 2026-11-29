package ro.upb.traveler.admin.reward;

import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.partner.PartnerResponse;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.StaffAuthentication;

/**
 * The partner's own store. Only role partner may use these endpoints, and no endpoint takes a store
 * id: the store is the one of the signed-in account.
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

  @PostMapping("/rewards/{rewardId}/removal")
  StoreRewardResponse remove(
      @PathVariable UUID rewardId,
      @Valid @RequestBody RemovalInput input,
      StaffAuthentication auth) {
    return rewards.removeFromMyStore(rewardId, input.reason(), auth.getStaff());
  }
}
