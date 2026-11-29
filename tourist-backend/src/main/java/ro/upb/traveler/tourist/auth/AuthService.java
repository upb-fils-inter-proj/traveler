package ro.upb.traveler.tourist.auth;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/** Turns a validated access token into a Traveler session. */
@Service
public class AuthService {

  private final AppUserRepository users;
  private final UserStatusCache cache;

  AuthService(AppUserRepository users, UserStatusCache cache) {
    this.users = users;
    this.cache = cache;
  }

  /**
   * Creates the account on the first login.
   *
   * @throws AccountDeactivatedException if the account is deactivated
   */
  public SessionDto startSession(Jwt token) {
    String issuer = token.getIssuer().toString();
    AppUser user = users.upsertOnLogin(issuer, token.getSubject());
    if (user.status() == AccountStatus.DEACTIVATED) {
      throw new AccountDeactivatedException();
    }
    cache.put(issuer, token.getSubject(), new CurrentUser(user.id(), user.status()));
    return new SessionDto(user.id(), user.status(), user.hasProfile());
  }

  /**
   * Drops the cached status of an account, so that the next request reads the database. Called
   * after the status changed (deactivation, reactivation, deletion): the change then applies at
   * once, and at the latest after the 60 seconds of the cache. Unknown accounts are ignored.
   */
  public void evictStatus(UUID userId) {
    users
        .findIdentityById(userId)
        .ifPresent(identity -> cache.evict(identity.issuer(), identity.subject(), userId));
  }

  /** Forgets the cached status of the user. Unknown users are ignored. */
  public void logout(Jwt token) {
    String issuer = token.getIssuer().toString();
    users
        .findByIdentity(issuer, token.getSubject())
        .ifPresent(user -> cache.evict(issuer, token.getSubject(), user.id()));
  }

  /**
   * Forgets the cached status of the account, so the next request reads it from the database. Call
   * it after the status changed, e.g. after the profile made the account active.
   */
  public void evictStatus(UUID userId) {
    cache.evictStatus(userId);
  }
}
