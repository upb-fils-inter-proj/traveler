package ro.upb.traveler.admin.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Errors answered as ProblemDetail (application/problem+json). */
public final class ApiErrors {

  private ApiErrors() {}

  public static ErrorResponseException of(HttpStatus status, String detail) {
    return new ErrorResponseException(
        status, ProblemDetail.forStatusAndDetail(status, detail), null);
  }

  public static ErrorResponseException notFound(String detail) {
    return of(HttpStatus.NOT_FOUND, detail);
  }

  public static ErrorResponseException conflict(String detail) {
    return of(HttpStatus.CONFLICT, detail);
  }

  /** A 409 with a machine-readable {@code code} property, e.g. EMAIL_TAKEN. */
  public static ErrorResponseException conflict(String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
    problem.setProperty("code", code);
    return new ErrorResponseException(HttpStatus.CONFLICT, problem, null);
  }

  /**
   * A 400 for a value the bean validation cannot judge; lists the field like the validation does.
   */
  public static ErrorResponseException invalid(String field, String message) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request has invalid fields.");
    problem.setProperty(
        "errors", java.util.List.of(java.util.Map.of("field", field, "message", message)));
    return new ErrorResponseException(HttpStatus.BAD_REQUEST, problem, null);
  }

  /** A 404 with a machine-readable {@code code} property, e.g. NO_STORE. */
  public static ErrorResponseException notFound(String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail);
    problem.setProperty("code", code);
    return new ErrorResponseException(HttpStatus.NOT_FOUND, problem, null);
  }

  /** A 409 with a {@code code} and more properties, e.g. {@code usedAt} of VOUCHER_USED. */
  public static ErrorResponseException conflict(
      String code, String detail, java.util.Map<String, Object> properties) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
    problem.setProperty("code", code);
    properties.forEach(problem::setProperty);
    return new ErrorResponseException(HttpStatus.CONFLICT, problem, null);
  }

  /** An error with a machine-readable {@code code} property, e.g. TOURIST_BACKEND_UNAVAILABLE. */
  public static ErrorResponseException of(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty("code", code);
    return new ErrorResponseException(status, problem, null);
  }
}
