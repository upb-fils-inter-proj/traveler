package ro.upb.traveler.tourist.rewards;

import java.util.List;

/** Answer of {@code GET /rewards}: the tourist's balance and the rewards that can be redeemed. */
record RewardsDto(int pointsBalance, List<RewardDto> rewards) {}
