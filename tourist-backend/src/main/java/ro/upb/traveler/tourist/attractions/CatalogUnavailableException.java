package ro.upb.traveler.tourist.attractions;

/** The admin backend cannot be reached and no copy of the catalogue is cached; answered as 503. */
public class CatalogUnavailableException extends RuntimeException {

  public CatalogUnavailableException(Throwable cause) {
    super("The attractions are not available right now", cause);
  }
}
