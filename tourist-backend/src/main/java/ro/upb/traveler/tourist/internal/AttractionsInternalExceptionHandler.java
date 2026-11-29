package ro.upb.traveler.tourist.internal;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import ro.upb.traveler.tourist.attractions.CatalogUnavailableException;
import ro.upb.traveler.tourist.danger.AttractionNotFoundException;

/**
 * Errors of the danger operation as ProblemDetail with the {@code code} the contract requires: 400
 * INVALID_REQUEST, 404 ATTRACTION_NOT_FOUND, 503 when there is no catalogue at all (the admin
 * backend treats any failure as pending).
 */
@RestControllerAdvice(assignableTypes = AttractionsInternalController.class)
class AttractionsInternalExceptionHandler extends ResponseEntityExceptionHandler {

  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty("code", code);
    return problem;
  }

  @ExceptionHandler(InvalidDangerRequestException.class)
  ProblemDetail invalid(InvalidDangerRequestException e) {
    return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", e.getMessage());
  }

  @ExceptionHandler(AttractionNotFoundException.class)
  ProblemDetail notFound(AttractionNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "ATTRACTION_NOT_FOUND", e.getMessage());
  }

  @ExceptionHandler(CatalogUnavailableException.class)
  ProblemDetail unavailable(CatalogUnavailableException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    String detail =
        ex.getBindingResult().getFieldErrors().stream()
            .findFirst()
            .map(f -> f.getField() + " " + f.getDefaultMessage())
            .orElse("The request is not valid.");
    return ResponseEntity.badRequest()
        .body(problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", detail));
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    return ResponseEntity.badRequest()
        .body(problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "The body is not valid JSON."));
  }
}
