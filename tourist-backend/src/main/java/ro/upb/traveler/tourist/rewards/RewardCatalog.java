package ro.upb.traveler.tourist.rewards;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The rewards as cached in Redis. Deactivated rewards and rewards without a location are not in it.
 * {@code version} is the highest reward version of the admin database, those included.
 */
record RewardCatalog(long version, List<Reward> rewards) {

  Optional<Reward> find(UUID id) {
    return rewards.stream().filter(r -> r.id().equals(id)).findFirst();
  }
}
