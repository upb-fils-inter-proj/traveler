package ro.upb.traveler.tourist.location;

import java.time.Instant;

/** The last reported position of a user, as kept in Redis under {@code pos:{userId}}. */
public record LatestPosition(double lat, double lon, float accuracyM, Instant recordedAt) {}
