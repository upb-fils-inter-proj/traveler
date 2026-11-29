package ro.upb.traveler.tourist.attractions;

import org.springframework.http.HttpStatus;

/** Why a check-in is refused. {@code code} is the {@code code} property of the ProblemDetail. */
enum ClaimError {
  INVALID_CODE(HttpStatus.CONFLICT, "This QR code is not valid."),
  ALREADY_CLAIMED(HttpStatus.CONFLICT, "You already claimed this attraction."),
  CLOSED(HttpStatus.CONFLICT, "This attraction is closed."),
  DANGEROUS(HttpStatus.CONFLICT, "This attraction is flagged as dangerous."),
  WEAK_GPS(HttpStatus.CONFLICT, "The GPS signal is too weak: accuracy must be 50 m or better."),
  TOO_FAR(HttpStatus.CONFLICT, "You are more than 50 m from the attraction."),
  PROFILE_INCOMPLETE(HttpStatus.FORBIDDEN, "Finish your profile before claiming attractions."),
  QR_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "QR check-in is not configured.");

  final HttpStatus status;
  final String detail;

  ClaimError(HttpStatus status, String detail) {
    this.status = status;
    this.detail = detail;
  }
}
