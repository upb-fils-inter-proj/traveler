package ro.upb.traveler.tourist.attractions;

/** The QR token is malformed, forged or signed with another key. */
class InvalidQrException extends RuntimeException {

  InvalidQrException(String message) {
    super(message);
  }
}
