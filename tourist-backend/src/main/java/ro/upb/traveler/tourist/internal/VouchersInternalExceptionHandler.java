package ro.upb.traveler.tourist.internal;

import java.util.Comparator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import ro.upb.traveler.tourist.rewards.VoucherScanException;

/**
 * Errors of the voucher scan as ProblemDetail (RFC 9457) with the {@code code} of the contract: 409
 * for a voucher that cannot be redeemed (with {@code usedAt} or {@code expiresAt} where it helps),
 * 400 {@code INVALID_REQUEST} for a bad body. The answers carry no tourist identity and never the
 * token.
 */
@RestControllerAdvice(assignableTypes = VouchersInternalController.class)
class VouchersInternalExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(VoucherScanException.class)
  ProblemDetail refused(VoucherScanException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    problem.setProperty("code", e.reason().name());
    if (e.at() != null) {
      switch (e.reason()) {
        case VOUCHER_USED -> problem.setProperty("usedAt", e.at().toString());
        case VOUCHER_EXPIRED -> problem.setProperty("expiresAt", e.at().toString());
        default -> {}
      }
    }
    return problem;
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    String fields =
        ex.getBindingResult().getFieldErrors().stream()
            .sorted(Comparator.comparing(f -> f.getField()))
            .map(f -> f.getField() + " " + f.getDefaultMessage())
            .reduce((a, b) -> a + "; " + b)
            .orElse("The request is invalid.");
    ProblemDetail problem = ex.getBody();
    problem.setDetail(fields);
    problem.setProperty("code", "INVALID_REQUEST");
    return handleExceptionInternal(ex, problem, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      org.springframework.http.converter.HttpMessageNotReadableException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request body is invalid.");
    problem.setProperty("code", "INVALID_REQUEST");
    return handleExceptionInternal(ex, problem, headers, status, request);
  }
}
