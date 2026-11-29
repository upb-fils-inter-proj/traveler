package ro.upb.traveler.tourist.attractions;

/** Body of {@code POST /claims}: the scanned token and the current GPS fix. */
record ClaimRequest(String qrToken, Double lat, Double lon, Double accuracyM) {

  /** The fix, checked for range; throws {@link InvalidRequestException} (400) when it is bad. */
  Coordinates position() {
    return Coordinates.required(lat, lon);
  }

  double accuracy() {
    if (accuracyM == null || !Double.isFinite(accuracyM) || accuracyM < 0) {
      throw new InvalidRequestException("accuracyM must be given and not negative");
    }
    return accuracyM;
  }

  String token() {
    if (qrToken == null || qrToken.isBlank()) {
      throw new InvalidRequestException("qrToken must be given");
    }
    return qrToken;
  }
}
