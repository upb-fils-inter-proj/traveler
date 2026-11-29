package ro.upb.traveler.tourist.rewards;

import java.util.UUID;

/**
 * Body of {@code POST /vouchers}. {@code partnerId} is only needed for a reward at several stores.
 */
record RedeemRequest(UUID rewardId, UUID partnerId) {}
