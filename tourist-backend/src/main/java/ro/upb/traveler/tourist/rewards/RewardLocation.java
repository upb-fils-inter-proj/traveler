package ro.upb.traveler.tourist.rewards;

import java.util.UUID;

/**
 * A partner store that offers a reward now (an active assignment at an active store), as the admin
 * backend sends it. The tourist backend keeps no partner or assignment table: the store is only
 * known through the rewards.
 */
record RewardLocation(UUID partnerId, String name, String address, double lat, double lon) {}
