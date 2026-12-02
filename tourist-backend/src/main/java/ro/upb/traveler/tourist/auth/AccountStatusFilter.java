package ro.upb.traveler.tourist.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs after the access token is validated. Finds the account of the token (Redis, then the
 * database), answers 403 when it is unknown or deactivated, and makes it available as {@link
 * CurrentUser}.
 *
 * <p>An account that never called POST /auth/session is refused, not created: the app always starts
 * a session first. Skipped for /auth/session (creates the account) and /auth/logout (must work for
 * every account), and for the public paths.
 */
class AccountStatusFilter extends OncePerRequestFilter {

  /** {@code code} of the 403 for a deactivated account (an administrator or a deletion request). */
  static final String ACCOUNT_DEACTIVATED = "ACCOUNT_DEACTIVATED";

  /** {@code code} of the 403 for an account that does not exist (for example already erased). */
  static final String ACCOUNT_UNKNOWN = "ACCOUNT_UNKNOWN";

  static final String CURRENT_USER = AccountStatusFilter.class.getName() + ".CURRENT_USER";

  private static final RequestMatcher SKIPPED =
      new OrRequestMatcher(
          new AntPathRequestMatcher("/auth/session"),
          new AntPathRequestMatcher("/auth/logout"),
          new AntPathRequestMatcher("/internal/**"));

  private final CurrentUserResolver resolver;
  private final ProblemResponses problems;

  AccountStatusFilter(CurrentUserResolver resolver, ProblemResponses problems) {
    this.resolver = resolver;
    this.problems = problems;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return SKIPPED.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication current = SecurityContextHolder.getContext().getAuthentication();
    // No token: the authorization rules decide (public path, or 401).
    if (current instanceof JwtAuthenticationToken token) {
      Jwt jwt = token.getToken();
      Optional<CurrentUser> user = resolver.resolve(jwt.getIssuer().toString(), jwt.getSubject());
      if (user.isEmpty()) {
        problems.write(
            response,
            HttpStatus.FORBIDDEN,
            "No session for this account. Call POST /auth/session first.",
            ACCOUNT_UNKNOWN);
        return;
      }
      if (user.get().status() == AccountStatus.DEACTIVATED) {
        problems.write(
            response, HttpStatus.FORBIDDEN, "This account is deactivated.", ACCOUNT_DEACTIVATED);
        return;
      }
      request.setAttribute(CURRENT_USER, user.get());
    }
    chain.doFilter(request, response);
  }
}
