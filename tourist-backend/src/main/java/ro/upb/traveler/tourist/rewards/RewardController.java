package ro.upb.traveler.tourist.rewards;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** The marketplace of the app. */
@RestController
class RewardController {

  private final RewardService rewards;

  RewardController(RewardService rewards) {
    this.rewards = rewards;
  }

  /** Redeemable rewards with their stores, the balance, and per reward {@code affordable}. */
  @GetMapping("/rewards")
  RewardsDto list(CurrentUser user) {
    return rewards.list(user.id());
  }
}
