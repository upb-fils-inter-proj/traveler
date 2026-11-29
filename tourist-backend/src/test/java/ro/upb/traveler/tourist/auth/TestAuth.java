package ro.upb.traveler.tourist.auth;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Lets controller slice tests of other packages use the real security setup (token validation,
 * account filter, {@link CurrentUser} parameter) with real signed tokens and no database. Import
 * it, autowire {@link Accounts} and register the signed-in users:
 *
 * <pre>
 * accounts.register("sub-1", userId, AccountStatus.PROFILE_PENDING);
 * mvc.perform(get("/me/profile").header("Authorization", TestAuth.bearer("sub-1")))
 * </pre>
 */
@TestConfiguration
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  WebConfig.class,
  CurrentUserArgumentResolver.class
})
public class TestAuth {

  public static final TestTokens TOKENS = new TestTokens();

  /** The Authorization header value of a valid token of this subject. */
  public static String bearer(String subject) {
    return "Bearer " + TOKENS.token(subject);
  }

  /** The accounts the filter knows, in place of the cache and the database. */
  public static class Accounts extends CurrentUserResolver {

    private final Map<String, CurrentUser> bySubject = new ConcurrentHashMap<>();

    Accounts() {
      super(null, null);
    }

    public void register(String subject, UUID userId, AccountStatus status) {
      bySubject.put(subject, new CurrentUser(userId, status));
    }

    @Override
    Optional<CurrentUser> resolve(String issuer, String subject) {
      return Optional.ofNullable(bySubject.get(subject));
    }
  }

  @Bean
  @Primary
  JwtDecoder testJwtDecoder() {
    return TOKENS.decoder();
  }

  @Bean
  @Primary
  Accounts accounts() {
    return new Accounts();
  }
}
