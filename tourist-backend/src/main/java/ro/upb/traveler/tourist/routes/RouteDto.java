package ro.upb.traveler.tourist.routes;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A route as the app sees it. {@code expiresAt} is the end of the local day (Europe/Bucharest).
 * {@code reason} is only set when no route could be made ({@code NO_ATTRACTIONS_IN_REACH}); then
 * {@code id} and {@code expiresAt} are null and there are no stops. {@code totalMinutes} is the
 * estimate of walking and visiting; it is null for routes made before it was stored.
 */
record RouteDto(
    UUID id,
    int durationMinutes,
    Integer totalMinutes,
    OffsetDateTime expiresAt,
    int stopsLeft,
    List<StopDto> stops,
    String reason) {

  static final String NO_ATTRACTIONS_IN_REACH = "NO_ATTRACTIONS_IN_REACH";

  record StopDto(
      UUID attractionId,
      int order,
      int pinnedPoints,
      LocationDto location,
      String name,
      boolean claimed) {}

  record LocationDto(double lat, double lon) {}

  static RouteDto empty(int durationMinutes) {
    return new RouteDto(null, durationMinutes, 0, null, 0, List.of(), NO_ATTRACTIONS_IN_REACH);
  }

  boolean isEmpty() {
    return stops.isEmpty();
  }
}
