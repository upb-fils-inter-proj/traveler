package ro.upb.traveler.tourist.location;

/** The fix is well formed but its time makes no sense (too old or in the future). */
public class InvalidLocationException extends RuntimeException {

  public InvalidLocationException(String message) {
    super(message);
  }
}
