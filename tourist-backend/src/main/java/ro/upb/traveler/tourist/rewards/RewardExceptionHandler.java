package ro.upb.traveler.tourist.rewards;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Errors of the reward endpoints as ProblemDetail (RFC 9457) with a {@code code} property. */
@RestControllerAdvice(assignableTypes = {RewardController.class, VoucherController.class})
class RewardExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler(RedemptionException.class)
  ProblemDetail refused(RedemptionException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.error().status, e.getMessage());
    problem.setProperty("code", e.error().name());
    e.properties().forEach(problem::setProperty);
    return problem;
  }

  @ExceptionHandler(InvalidRewardRequestException.class)
  ProblemDetail invalid(InvalidRewardRequestException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
  }

  @ExceptionHandler(RewardsUnavailableException.class)
  ProblemDetail unavailable(RewardsUnavailableException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
  }
}
