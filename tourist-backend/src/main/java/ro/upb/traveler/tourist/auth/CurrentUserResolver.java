package ro.upb.traveler.tourist.auth;

import java.util.Optional;
import org.springframework.stereotype.Service;

/** Finds the user of a token identity: Redis first, then the database. */
@Service
class CurrentUserResolver {

  private final UserStatusCache cache;
  private final AppUserRepository users;

  CurrentUserResolver(UserStatusCache cache, AppUserRepository users) {
    this.cache = cache;
    this.users = users;
  }

  /** Empty when the identity never started a session. */
  Optional<CurrentUser> resolve(String issuer, String subject) {
    Optional<CurrentUser> cached = cache.find(issuer, subject);
    if (cached.isPresent()) {
      return cached;
    }
    Optional<CurrentUser> user =
        users.findByIdentity(issuer, subject).map(u -> new CurrentUser(u.id(), u.status()));
    user.ifPresent(u -> cache.put(issuer, subject, u));
    return user;
  }
}
