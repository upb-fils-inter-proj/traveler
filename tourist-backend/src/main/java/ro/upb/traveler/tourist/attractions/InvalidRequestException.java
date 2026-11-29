package ro.upb.traveler.tourist.attractions;

/** A bad request parameter; answered as 400. */
class InvalidRequestException extends RuntimeException {

  InvalidRequestException(String message) {
    super(message);
  }
}
