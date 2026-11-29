package ro.upb.traveler.tourist.routes;

import java.util.ArrayList;
import java.util.List;
import ro.upb.traveler.tourist.attractions.RouteCandidate;

/**
 * Orders the stops of a route with the nearest-neighbour heuristic. Pure: no database, no clock.
 *
 * <p>From the user's position it repeatedly walks to the closest remaining candidate. The time of a
 * leg is the straight-line (haversine) distance times {@link #DETOUR_FACTOR}, at {@link
 * #WALKING_KMH}, plus the {@code visitMinutes} of the attraction. A candidate is added only when
 * the total stays within the chosen duration; the first one that does not fit ends the route (the
 * others are farther away). At most {@link #MAX_STOPS} stops. O(n²) for n candidates, which is
 * negligible for the 10 to 100 attractions of the catalogue.
 */
final class RouteGenerator {

  static final int MAX_STOPS = 7;

  /** Walking speed used for the estimate. */
  static final double WALKING_KMH = 4.5;

  /** Streets are longer than the straight line; the estimate multiplies the distance by this. */
  static final double DETOUR_FACTOR = 1.3;

  private static final double EARTH_RADIUS_M = 6_371_008.8;
  private static final double METERS_PER_MINUTE = WALKING_KMH * 1000 / 60;

  /** The stops in order and the estimated total time (walking and visiting) in minutes. */
  record Result(List<RouteStop> stops, int totalMinutes) {}

  Result generate(double lat, double lon, List<RouteCandidate> candidates, int minutes) {
    List<RouteCandidate> remaining = new ArrayList<>(candidates);
    List<RouteStop> stops = new ArrayList<>();
    double total = 0;
    double currentLat = lat;
    double currentLon = lon;
    while (stops.size() < MAX_STOPS && !remaining.isEmpty()) {
      int nearest = 0;
      double nearestDistance = Double.MAX_VALUE;
      for (int i = 0; i < remaining.size(); i++) {
        RouteCandidate c = remaining.get(i);
        double d = distanceM(currentLat, currentLon, c.lat(), c.lon());
        if (d < nearestDistance) {
          nearestDistance = d;
          nearest = i;
        }
      }
      RouteCandidate next = remaining.get(nearest);
      double leg = walkingMinutes(nearestDistance) + next.visitMinutes();
      if (total + leg > minutes) {
        break;
      }
      total += leg;
      remaining.remove(nearest);
      stops.add(
          new RouteStop(
              next.id(), stops.size() + 1, next.pointValue(), next.name(), next.lat(), next.lon()));
      currentLat = next.lat();
      currentLon = next.lon();
    }
    return new Result(List.copyOf(stops), (int) Math.ceil(total));
  }

  /** Minutes to walk {@code meters} of straight line, with the detour factor. */
  static double walkingMinutes(double meters) {
    return meters * DETOUR_FACTOR / METERS_PER_MINUTE;
  }

  /** Great-circle distance in meters (haversine). */
  static double distanceM(double lat1, double lon1, double lat2, double lon2) {
    double p1 = Math.toRadians(lat1);
    double p2 = Math.toRadians(lat2);
    double dp = p2 - p1;
    double dl = Math.toRadians(lon2 - lon1);
    double a =
        Math.sin(dp / 2) * Math.sin(dp / 2)
            + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
    return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
  }
}
