package ro.upb.traveler.tourist.internal;

/**
 * A danger request that the contract allows but the rules do not; answered as 400 INVALID_REQUEST.
 */
class InvalidDangerRequestException extends RuntimeException {

  InvalidDangerRequestException(String message) {
    super(message);
  }
}
