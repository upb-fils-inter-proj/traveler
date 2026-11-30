package ro.upb.traveler.admin.reward;

import java.util.UUID;
import ro.upb.traveler.admin.attraction.GeoPoint;

/** A store where a reward can be redeemed. */
public record RewardLocation(UUID partnerId, String name, String address, GeoPoint location) {}
