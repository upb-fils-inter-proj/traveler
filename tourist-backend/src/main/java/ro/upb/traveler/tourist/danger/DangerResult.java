package ro.upb.traveler.tourist.danger;

/**
 * What one call did: the tourists who got points (and a notification) and the points of the stops.
 * The route bonus paid when a danger award completes a route is not counted here.
 */
public record DangerResult(int affectedTourists, int pointsAwarded) {

  static final DangerResult NONE = new DangerResult(0, 0);
}
