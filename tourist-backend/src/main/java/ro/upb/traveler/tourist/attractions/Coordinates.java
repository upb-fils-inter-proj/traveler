package ro.upb.traveler.tourist.attractions;

/** A position on the map (WGS 84), checked for range. */
public record Coordinates(double lat, double lon) {

  /**
   * The position of the optional {@code lat} and {@code lon} parameters, or null when neither is
   * given.
   */
  static Coordinates optional(Double lat, Double lon) {
    if (lat == null && lon == null) {
      return null;
    }
    return required(lat, lon);
  }

  /**
   * The position of the {@code lat} and {@code lon} parameters; both must be given and in range.
   */
  public static Coordinates required(Double lat, Double lon) {
    if (lat == null || lon == null) {
      throw new InvalidRequestException("lat and lon must be given together");
    }
    if (!Double.isFinite(lat) || lat < -90 || lat > 90) {
      throw new InvalidRequestException("lat must be between -90 and 90");
    }
    if (!Double.isFinite(lon) || lon < -180 || lon > 180) {
      throw new InvalidRequestException("lon must be between -180 and 180");
    }
    return new Coordinates(lat, lon);
  }
}
