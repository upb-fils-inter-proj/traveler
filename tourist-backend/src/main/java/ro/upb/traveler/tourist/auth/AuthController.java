package ro.upb.traveler.tourist.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {

  private final AuthService auth;

  AuthController(AuthService auth) {
    this.auth = auth;
  }

  /** Called by the app after login and at every cold start. */
  @PostMapping("/auth/session")
  SessionDto startSession(@AuthenticationPrincipal Jwt token) {
    return auth.startSession(token);
  }

  /** The app revokes the refresh token in authentik itself. This only clears the cache. */
  @PostMapping("/auth/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(@AuthenticationPrincipal Jwt token) {
    auth.logout(token);
  }

  @ExceptionHandler(AccountDeactivatedException.class)
  ProblemDetail deactivated(AccountDeactivatedException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
    problem.setProperty("code", AccountStatusFilter.ACCOUNT_DEACTIVATED);
    return problem;
  }
}
