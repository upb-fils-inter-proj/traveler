package ro.upb.traveler.tourist.profile;

import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.Feature;
import ro.upb.traveler.tourist.features.RequiresFeature;
import ro.upb.traveler.tourist.sms.SmsRejectedException;
import ro.upb.traveler.tourist.sms.SmsUnavailableException;

/**
 * Profile setup of a new tourist: phone verification, then the profile. Sending a code and saving
 * the profile need the SMS provider, so they need the {@code profile} feature. Reading the profile
 * does not (it only reads the database), and the app does not need it to start: the session answer
 * of {@code POST /auth/session} carries {@code profileComplete}.
 */
@RestController
class ProfileController {

  private static final long PROVIDER_LIMIT_RETRY_SECONDS = 600;

  private final ProfileService profiles;
  private final PhoneVerificationService verification;

  ProfileController(ProfileService profiles, PhoneVerificationService verification) {
    this.profiles = profiles;
    this.verification = verification;
  }

  /** Sends a code by SMS. The answer has no body: the code is never returned. */
  @PostMapping("/me/phone/send-code")
  @RequiresFeature(Feature.PROFILE)
  @ResponseStatus(HttpStatus.ACCEPTED)
  void sendCode(CurrentUser user, @Valid @RequestBody SendCodeRequest request) {
    verification.sendCode(user.id(), request.phone());
  }

  /** Creates or updates the profile, and activates the account. */
  @PutMapping("/me/profile")
  @RequiresFeature(Feature.PROFILE)
  ProfileDto saveProfile(CurrentUser user, @Valid @RequestBody ProfileRequest request) {
    return profiles.save(user, request);
  }

  @GetMapping("/me/profile")
  ProfileDto profile(CurrentUser user) {
    return profiles.find(user.id()).orElseThrow(ApiException::profileNotFound);
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<ProblemDetail> apiError(ApiException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
    problem.setProperty("code", e.code());
    if (!e.fieldErrors().isEmpty()) {
      problem.setProperty("errors", e.fieldErrors());
    }
    ResponseEntity.BodyBuilder response = ResponseEntity.status(e.status());
    if (e.retryAfterSeconds() > 0) {
      response.header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()));
    }
    return response.body(problem);
  }

  /**
   * The provider failed, timed out or its breaker is open. Same answer as a feature that is off, so
   * the app shows the same banner at once, before the flag changes.
   */
  @ExceptionHandler(SmsRejectedException.InvalidPhone.class)
  ResponseEntity<ProblemDetail> providerRejectedPhone() {
    return apiError(ApiException.invalidPhone());
  }

  @ExceptionHandler(SmsRejectedException.NotReachable.class)
  ResponseEntity<ProblemDetail> providerCannotReachPhone() {
    return apiError(ApiException.phoneNotReachable());
  }

  /** The provider's own limit for one number; Twilio does not say when it ends. */
  @ExceptionHandler(SmsRejectedException.TooManyRequests.class)
  ResponseEntity<ProblemDetail> providerRateLimited() {
    return apiError(ApiException.rateLimited(PROVIDER_LIMIT_RETRY_SECONDS));
  }

  @ExceptionHandler(SmsUnavailableException.class)
  ResponseEntity<ProblemDetail> smsUnavailable(SmsUnavailableException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE,
            "This feature is temporarily unavailable. Try again later.");
    problem.setProperty("code", Feature.UNAVAILABLE_CODE);
    problem.setProperty("feature", Feature.PROFILE.key());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .header(HttpHeaders.RETRY_AFTER, "10")
        .body(problem);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException e) {
    List<Map<String, String>> errors =
        e.getBindingResult().getFieldErrors().stream()
            .map(error ->
                Map.of(
                    "field", error.getField(), "code", String.valueOf(error.getDefaultMessage())))
            .sorted(
                java.util.Comparator.comparing((Map<String, String> m) -> m.get("field"))
                    .thenComparing(m -> m.get("code")))
            .toList();
    boolean age =
        errors.stream().anyMatch(m -> ApiException.AGE_NOT_CONFIRMED.equals(m.get("code")));
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_REQUEST,
            age
                ? "The profile cannot be saved: the app is for users aged 16 and over."
                : "The request is not valid.");
    problem.setProperty("code", "VALIDATION_FAILED");
    problem.setProperty("errors", errors);
    return ResponseEntity.badRequest().body(problem);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ProblemDetail> unreadable(HttpMessageNotReadableException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_REQUEST, "The request body is not valid JSON.");
    problem.setProperty("code", "MALFORMED_REQUEST");
    return ResponseEntity.badRequest().body(problem);
  }
}
