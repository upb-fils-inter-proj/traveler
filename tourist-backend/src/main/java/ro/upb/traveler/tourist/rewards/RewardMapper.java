package ro.upb.traveler.tourist.rewards;

import java.util.List;
import ro.upb.traveler.tourist.adminclient.model.InternalReward;
import ro.upb.traveler.tourist.adminclient.model.InternalRewardLocation;
import ro.upb.traveler.tourist.adminclient.model.RewardChanges;

/** Turns the answer of the admin backend into the catalogue of rewards that can be redeemed. */
final class RewardMapper {

  private RewardMapper() {}

  /**
   * Deactivated rewards and rewards without an active location are dropped, so a reward that is
   * deactivated or removed from its last store disappears with the next refresh.
   */
  static RewardCatalog toCatalog(RewardChanges changes) {
    List<Reward> rewards =
        changes.getRewards().stream()
            .filter(r -> r.getStatus() == InternalReward.StatusEnum.ACTIVE)
            .filter(r -> !r.getLocations().isEmpty())
            .map(RewardMapper::map)
            .toList();
    return new RewardCatalog(changes.getVersion(), rewards);
  }

  private static Reward map(InternalReward r) {
    return new Reward(
        r.getId(),
        r.getTitle(),
        r.getDescription(),
        r.getPointCost(),
        r.getVoucherValidDays(),
        r.getAvailableFrom() == null ? null : r.getAvailableFrom().toInstant(),
        r.getAvailableUntil() == null ? null : r.getAvailableUntil().toInstant(),
        r.getLocations().stream().map(RewardMapper::map).toList());
  }

  private static RewardLocation map(InternalRewardLocation l) {
    return new RewardLocation(
        l.getPartnerId(),
        l.getName(),
        l.getAddress(),
        l.getLocation().getLat(),
        l.getLocation().getLon());
  }
}
