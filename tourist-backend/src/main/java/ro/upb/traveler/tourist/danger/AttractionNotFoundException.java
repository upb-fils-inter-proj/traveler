package ro.upb.traveler.tourist.danger;

/** The attraction is not in the catalogue (unknown or removed). */
public class AttractionNotFoundException extends RuntimeException {

  public AttractionNotFoundException() {
    super("No attraction with this id.");
  }
}
