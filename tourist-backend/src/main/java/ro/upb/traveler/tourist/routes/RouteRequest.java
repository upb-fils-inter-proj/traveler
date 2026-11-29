package ro.upb.traveler.tourist.routes;

import java.util.Set;
import ro.upb.traveler.tourist.attractions.Coordinates;
import ro.upb.traveler.tourist.attractions.InvalidRequestException;

/** Body of {@code POST /routes}: the current position and the wanted duration. */
record RouteRequest(Double lat, Double lon, Integer durationMinutes) {

  static final Set<Integer> DURATIONS = Set.of(30, 60, 120);

  Coordinates position() {
    return Coordinates.required(lat, lon);
  }

  int minutes() {
    if (durationMinutes == null || !DURATIONS.contains(durationMinutes)) {
      throw new InvalidRequestException("durationMinutes must be 30, 60 or 120");
    }
    return durationMinutes;
  }
}
