package ro.upb.traveler.tourist.attractions;

/** A bad request parameter; answered as 400. */
public class InvalidRequestException extends RuntimeException {

  public InvalidRequestException(String message) {
    super(message);
  }
}
