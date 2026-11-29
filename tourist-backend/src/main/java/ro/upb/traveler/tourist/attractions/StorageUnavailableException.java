package ro.upb.traveler.tourist.attractions;

/** The object storage is not configured or cannot be reached; answered as 503. */
class StorageUnavailableException extends RuntimeException {

  StorageUnavailableException(Throwable cause) {
    super("The photo storage is not available right now", cause);
  }
}
