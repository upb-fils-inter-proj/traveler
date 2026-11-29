package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.adminclient.model.InternalReward.StatusEnum;

class RewardMapperTest {

  private final UUID active = UUID.randomUUID();

  @Test
  void deactivatedRewardsAndRewardsWithoutStoresAreDropped() {
    RewardCatalog catalog =
        RewardMapper.toCatalog(
            RewardFixtures.changes(
                9,
                RewardFixtures.adminReward(
                    active,
                    StatusEnum.ACTIVE,
                    "Coffee",
                    150,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Central")),
                RewardFixtures.adminReward(
                    UUID.randomUUID(),
                    StatusEnum.DEACTIVATED,
                    "Old",
                    10,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Central")),
                RewardFixtures.adminReward(UUID.randomUUID(), StatusEnum.ACTIVE, "Nowhere", 20)));

    assertThat(catalog.version()).isEqualTo(9);
    assertThat(catalog.rewards()).extracting(Reward::id).containsExactly(active);
  }

  @Test
  void theFieldsAreCopied() {
    RewardCatalog catalog =
        RewardMapper.toCatalog(
            RewardFixtures.changes(
                1,
                RewardFixtures.adminReward(
                    active,
                    StatusEnum.ACTIVE,
                    "Coffee",
                    150,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Central"))));

    Reward reward = catalog.find(active).orElseThrow();
    assertThat(reward.title()).isEqualTo("Coffee");
    assertThat(reward.pointCost()).isEqualTo(150);
    assertThat(reward.voucherValidDays()).isEqualTo(30);
    assertThat(reward.locations()).hasSize(1);
    assertThat(reward.locations().get(0).name()).isEqualTo("Central");
    assertThat(reward.locations().get(0).lat()).isEqualTo(45.64);
  }
}
