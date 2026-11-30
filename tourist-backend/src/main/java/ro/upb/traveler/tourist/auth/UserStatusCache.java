package ro.upb.traveler.tourist.auth;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis cache of the account status: {@code user-status:{id}} holds the status for 60 seconds,
 * {@code user-id:{issuer}|{subject}} maps a token identity to the user id. It is only a cache: when
 * Redis cannot be reached every method logs a warning and behaves as a miss, so callers use the
 * database.
 */
@Component
class UserStatusCache {

  static final Duration TTL = Duration.ofSeconds(60);

  private static final Logger log = LoggerFactory.getLogger(UserStatusCache.class);

  private final StringRedisTemplate redis;

  UserStatusCache(StringRedisTemplate redis) {
    this.redis = redis;
  }

  static String statusKey(UUID id) {
    return "user-status:" + id;
  }

  static String identityKey(String issuer, String subject) {
    return "user-id:" + issuer + "|" + subject;
  }

  /** The cached user of this token identity, or empty on a miss or when Redis is down. */
  Optional<CurrentUser> find(String issuer, String subject) {
    try {
      String id = redis.opsForValue().get(identityKey(issuer, subject));
      if (id == null) {
        return Optional.empty();
      }
      UUID userId = UUID.fromString(id);
      String status = redis.opsForValue().get(statusKey(userId));
      return status == null
          ? Optional.empty()
          : Optional.of(new CurrentUser(userId, AccountStatus.fromValue(status)));
    } catch (RuntimeException e) {
      warn(e);
      return Optional.empty();
    }
  }

  void put(String issuer, String subject, CurrentUser user) {
    try {
      redis.opsForValue().set(identityKey(issuer, subject), user.id().toString(), TTL);
      redis.opsForValue().set(statusKey(user.id()), user.status().value(), TTL);
    } catch (RuntimeException e) {
      warn(e);
    }
  }

  void evict(String issuer, String subject, UUID id) {
    try {
      redis.delete(java.util.List.of(statusKey(id), identityKey(issuer, subject)));
    } catch (RuntimeException e) {
      warn(e);
    }
  }

  /** Removes only the status. The token identity keeps pointing to the same user id. */
  void evictStatus(UUID id) {
    try {
      redis.delete(statusKey(id));
    } catch (RuntimeException e) {
      warn(e);
    }
  }

  private static void warn(RuntimeException e) {
    log.warn("Redis is not available, using the database for the account status: {}", e.toString());
  }
}
