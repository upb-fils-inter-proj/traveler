package ro.upb.traveler.tourist.profile;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import ro.upb.traveler.tourist.sms.VerificationResult;

/**
 * An error the app has to tell apart. It becomes a ProblemDetail with the property {@code code}
 * (CODE_INVALID, CODE_EXPIRED, TOO_MANY_ATTEMPTS, PHONE_ALREADY_USED, RATE_LIMITED,
 * VALIDATION_FAILED, PROFILE_NOT_FOUND), and for validation errors {@code errors}: a list of {@code
 * {field, code}}.
 */
class ApiException extends RuntimeException {

  static final String AGE_NOT_CONFIRMED = "AGE_NOT_CONFIRMED";

  private final HttpStatus status;
  private final String code;
  private final List<Map<String, String>> fieldErrors;
  private final long retryAfterSeconds;

  private ApiException(
      HttpStatus status,
      String code,
      String message,
      List<Map<String, String>> fieldErrors,
      long retryAfterSeconds) {
    super(message);
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
    this.retryAfterSeconds = retryAfterSeconds;
  }

  static ApiException invalidPhone() {
    return new ApiException(
        HttpStatus.BAD_REQUEST,
        "VALIDATION_FAILED",
        "The phone number must be in international format, e.g. +40721234567.",
        List.of(Map.of("field", "phone", "code", "PHONE_INVALID")),
        0);
  }

  /** The provider cannot send to this number (trial account, blocked country, landline). */
  static ApiException phoneNotReachable() {
    return new ApiException(
        HttpStatus.BAD_REQUEST,
        "VALIDATION_FAILED",
        "A code cannot be sent to this phone number. Use another number.",
        List.of(Map.of("field", "phone", "code", "PHONE_NOT_REACHABLE")),
        0);
  }

  static ApiException phoneTaken() {
    return new ApiException(
        HttpStatus.CONFLICT,
        "PHONE_ALREADY_USED",
        "This phone number belongs to another account.",
        List.of(),
        0);
  }

  static ApiException rateLimited(long retryAfterSeconds) {
    return new ApiException(
        HttpStatus.TOO_MANY_REQUESTS,
        "RATE_LIMITED",
        "Too many codes requested. Try again later.",
        List.of(),
        retryAfterSeconds);
  }

  static ApiException profileNotFound() {
    return new ApiException(
        HttpStatus.NOT_FOUND,
        "PROFILE_NOT_FOUND",
        "This account has no profile yet.",
        List.of(),
        0);
  }

  /** For a result of the provider other than VALID. */
  static ApiException codeRejected(VerificationResult result) {
    return switch (result) {
      case INVALID ->
          new ApiException(
              HttpStatus.BAD_REQUEST, "CODE_INVALID", "The code is wrong.", List.of(), 0);
      case EXPIRED ->
          new ApiException(
              HttpStatus.BAD_REQUEST,
              "CODE_EXPIRED",
              "The code has expired or was already used. Request a new one.",
              List.of(),
              0);
      case TOO_MANY_ATTEMPTS ->
          new ApiException(
              HttpStatus.BAD_REQUEST,
              "TOO_MANY_ATTEMPTS",
              "Too many wrong attempts. Request a new code.",
              List.of(),
              0);
      case VALID -> throw new IllegalArgumentException("A valid code is not an error");
    };
  }

  HttpStatus status() {
    return status;
  }

  String code() {
    return code;
  }

  List<Map<String, String>> fieldErrors() {
    return fieldErrors;
  }

  long retryAfterSeconds() {
    return retryAfterSeconds;
  }
}
