package ro.upb.traveler.tourist.account;

/** The object storage is not configured or cannot be reached; answered as 503. */
class ExportStorageUnavailableException extends RuntimeException {

  ExportStorageUnavailableException(Throwable cause) {
    super("The storage of the export files is not available right now", cause);
  }
}
