package ro.upb.traveler.tourist.routes;

/**
 * The bonus for completing a route (FR-08): 50% of the pinned points of its stops, rounded down.
 */
final class RouteBonus {

  private RouteBonus() {}

  static int of(int pinnedPointsOfAllStops) {
    return Math.max(0, pinnedPointsOfAllStops) / 2;
  }
}
