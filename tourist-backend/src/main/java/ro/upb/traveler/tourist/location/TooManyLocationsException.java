package ro.upb.traveler.tourist.location;

/** The user sent more fixes per second than allowed. */
public class TooManyLocationsException extends RuntimeException {

  public TooManyLocationsException() {
    super("Too many location reports. Send at most one every 5 seconds.");
  }
}
