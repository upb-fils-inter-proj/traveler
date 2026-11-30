package ro.upb.traveler.tourist.rewards;

import java.util.List;
import java.util.UUID;

/** A reward of the marketplace for one tourist. */
record RewardDto(
    UUID id,
    String title,
    String description,
    int pointCost,
    int voucherValidDays,
    boolean affordable,
    int missingPoints,
    List<LocationDto> locations) {

  record LocationDto(UUID partnerId, String name, String address, GeoDto location) {}

  record GeoDto(double lat, double lon) {}

  static RewardDto of(Reward r, int balance) {
    return new RewardDto(
        r.id(),
        r.title(),
        r.description(),
        r.pointCost(),
        r.voucherValidDays(),
        r.isAffordable(balance),
        r.missingPoints(balance),
        r.locations().stream()
            .map(l ->
                new LocationDto(l.partnerId(), l.name(), l.address(), new GeoDto(l.lat(), l.lon())))
            .toList());
  }
}
