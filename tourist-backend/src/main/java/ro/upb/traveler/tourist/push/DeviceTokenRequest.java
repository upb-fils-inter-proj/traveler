package ro.upb.traveler.tourist.push;

/** Body of {@code PUT /me/device-token}. */
record DeviceTokenRequest(String platform, String token) {}
