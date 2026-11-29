package ro.upb.traveler.tourist.account;

import org.springframework.http.HttpStatus;

/** A refused account request; answered with the status and a stable {@code code}. */
class AccountException extends RuntimeException {

  private final HttpStatus status;
  private final String code;

  AccountException(HttpStatus status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  HttpStatus status() {
    return status;
  }

  String code() {
    return code;
  }

  static AccountException notFound() {
    return new AccountException(HttpStatus.NOT_FOUND, "EXPORT_NOT_FOUND", "No such export.");
  }

  static AccountException notReady() {
    return new AccountException(
        HttpStatus.CONFLICT, "EXPORT_NOT_READY", "The export is not ready yet.");
  }

  static AccountException expired() {
    return new AccountException(
        HttpStatus.GONE, "EXPORT_EXPIRED", "The export expired. Request a new one.");
  }
}
