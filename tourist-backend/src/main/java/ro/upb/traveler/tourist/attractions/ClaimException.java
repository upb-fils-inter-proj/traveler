package ro.upb.traveler.tourist.attractions;

/** A refused check-in. */
class ClaimException extends RuntimeException {

  private final ClaimError error;

  ClaimException(ClaimError error) {
    super(error.detail);
    this.error = error;
  }

  ClaimError error() {
    return error;
  }
}
