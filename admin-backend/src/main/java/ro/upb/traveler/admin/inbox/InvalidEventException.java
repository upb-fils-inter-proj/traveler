package ro.upb.traveler.admin.inbox;

/** The batch cannot be processed as a whole; nothing was recorded. */
public class InvalidEventException extends RuntimeException {

  public InvalidEventException(String message) {
    super(message);
  }
}
