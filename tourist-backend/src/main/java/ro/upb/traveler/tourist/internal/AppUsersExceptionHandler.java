package ro.upb.traveler.tourist.internal;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Errors of the app-users operations as the Problem schema of the contract: ProblemDetail with the
 * {@code code} INVALID_REQUEST or APP_USER_NOT_FOUND.
 */
@RestControllerAdvice(assignableTypes = AppUsersInternalController.class)
class AppUsersExceptionHandler {

  @ExceptionHandler(AppUserNotFoundException.class)
  ProblemDetail notFound(AppUserNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "APP_USER_NOT_FOUND", e.getMessage());
  }

  @ExceptionHandler({
    ConstraintViolationException.class,
    HandlerMethodValidationException.class,
    MethodArgumentTypeMismatchException.class
  })
  ProblemDetail invalid(Exception e) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "INVALID_REQUEST",
        "query must have at most 100 characters, page must be 0 or more, size must be between 1"
            + " and 100, and id must be a UUID.");
  }

  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty("code", code);
    return problem;
  }
}
