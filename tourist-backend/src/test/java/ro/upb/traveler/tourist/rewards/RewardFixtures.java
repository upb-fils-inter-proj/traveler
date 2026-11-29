package ro.upb.traveler.tourist.rewards;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import ro.upb.traveler.tourist.adminclient.model.GeoPoint;
import ro.upb.traveler.tourist.adminclient.model.InternalReward;
import ro.upb.traveler.tourist.adminclient.model.InternalRewardLocation;
import ro.upb.traveler.tourist.adminclient.model.RewardChanges;

/** Rewards, stores and keys for the tests. */
final class RewardFixtures {

  static final UUID CENTRAL = UUID.fromString("11111111-1111-1111-1111-111111111111");
  static final UUID OLD_TOWN = UUID.fromString("22222222-2222-2222-2222-222222222222");

  private RewardFixtures() {}

  static KeyPair newKeyPair() {
    try {
      return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static RewardLocation store(UUID partnerId, String name) {
    return new RewardLocation(partnerId, name, "Strada " + name + " 1, Brasov", 45.64, 25.59);
  }

  static Reward reward(UUID id, String title, int cost, RewardLocation... stores) {
    return new Reward(id, title, "About " + title, cost, 30, null, null, List.of(stores));
  }

  static InternalRewardLocation adminStore(UUID partnerId, String name) {
    return new InternalRewardLocation()
        .partnerId(partnerId)
        .name(name)
        .address("Strada " + name + " 1, Brasov")
        .location(new GeoPoint().lat(45.64).lon(25.59));
  }

  static InternalReward adminReward(
      UUID id,
      InternalReward.StatusEnum status,
      String title,
      int cost,
      InternalRewardLocation... stores) {
    return new InternalReward()
        .id(id)
        .status(status)
        .title(title)
        .description("About " + title)
        .pointCost(cost)
        .voucherValidDays(30)
        .availableFrom((OffsetDateTime) null)
        .availableUntil((OffsetDateTime) null)
        .version(5L)
        .locations(List.of(stores));
  }

  static RewardChanges changes(long version, InternalReward... rewards) {
    return new RewardChanges().version(version).rewards(List.of(rewards));
  }
}
