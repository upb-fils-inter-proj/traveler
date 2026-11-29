package ro.upb.traveler.tourist.attractions;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Errors of the attraction endpoints as ProblemDetail (RFC 9457), also for bad parameters. */
@RestControllerAdvice(assignableTypes = {AttractionController.class, ClaimController.class})
class AttractionExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(InvalidRequestException.class)
  ProblemDetail invalid(InvalidRequestException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
  }

  /** 409 with a {@code code} property, 403 for an incomplete profile, 503 without a QR key. */
  @ExceptionHandler(ClaimException.class)
  ProblemDetail refused(ClaimException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.error().status, e.getMessage());
    problem.setProperty("code", e.error().name());
    return problem;
  }

  @ExceptionHandler({CatalogUnavailableException.class, StorageUnavailableException.class})
  ProblemDetail unavailable(RuntimeException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
  }
}
