package ro.upb.traveler.tourist.danger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Answer of {@code GET /routes/current/alerts}. {@code serverTime} is the {@code since} for the
 * next poll; it is a few seconds in the past on purpose (see {@link AlertService}).
 */
record AlertsDto(List<AlertDto> alerts, Instant serverTime) {

  record AlertDto(
      UUID attractionId,
      String name,
      String dangerMessage,
      int dangerRadiusM,
      Location location,
      Instant flaggedAt,
      int pointsAwarded) {}

  record Location(double lat, double lon) {}
}
