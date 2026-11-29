package ro.upb.traveler.tourist.account;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errors of /me/export* and DELETE /me as ProblemDetail (RFC 9457) with a {@code code}. */
@RestControllerAdvice(assignableTypes = {ExportController.class, AccountController.class})
class AccountExceptionHandler {

  @ExceptionHandler(AccountException.class)
  ProblemDetail refused(AccountException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
    problem.setProperty("code", e.code());
    return problem;
  }

  @ExceptionHandler(ExportStorageUnavailableException.class)
  ProblemDetail unavailable(ExportStorageUnavailableException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
  }
}
