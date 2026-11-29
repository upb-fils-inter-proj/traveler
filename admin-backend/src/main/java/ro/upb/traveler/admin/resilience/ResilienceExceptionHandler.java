package ro.upb.traveler.admin.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

/**
 * A call to the tourist backend that fails answers 502 (bad gateway) with code {@code
 * UPSTREAM_UNAVAILABLE}. While its circuit breaker is open the call fails at once, so a partner who
 * scans a voucher while the tourist backend is down gets the 502 immediately instead of after a
 * timeout. (The calls to authentik and to the object storage turn failures into their own answers:
 * 502 for the staff endpoints and 503 for the photos.)
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ResilienceExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ResilienceExceptionHandler.class);

  @ExceptionHandler({CallNotPermittedException.class, ResourceAccessException.class})
  ProblemDetail upstreamUnavailable(Exception e) {
    log.debug("The tourist backend is not available: {}", e.getMessage());
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_GATEWAY, "The tourist backend is not answering. Try again shortly.");
    problem.setProperty("code", "UPSTREAM_UNAVAILABLE");
    return problem;
  }
}
