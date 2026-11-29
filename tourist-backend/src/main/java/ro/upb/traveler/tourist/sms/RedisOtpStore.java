package ro.upb.traveler.tourist.sms;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Keeps the code in the Redis hash {@code otp:{phone}} with fields salt, hash and attempts. */
class RedisOtpStore implements OtpStore {

  private final StringRedisTemplate redis;

  RedisOtpStore(StringRedisTemplate redis) {
    this.redis = redis;
  }

  static String key(String phoneE164) {
    return "otp:" + phoneE164;
  }

  @Override
  @SuppressWarnings("unchecked")
  public void save(String phoneE164, Otp otp, Duration ttl) {
    String key = key(phoneE164);
    Map<String, String> fields =
        Map.of(
            "salt", otp.salt(), "hash", otp.hash(), "attempts", Integer.toString(otp.attempts()));
    // One transaction, so a code never exists without its expiry.
    redis.execute(
        new SessionCallback<List<Object>>() {
          @Override
          public <K, V> List<Object> execute(RedisOperations<K, V> operations)
              throws DataAccessException {
            operations.multi();
            operations.delete((K) key);
            operations.opsForHash().putAll((K) key, (Map<Object, Object>) (Map<?, ?>) fields);
            operations.expire((K) key, ttl);
            return operations.exec();
          }
        });
  }

  @Override
  public Optional<Otp> find(String phoneE164) {
    Map<Object, Object> fields = redis.opsForHash().entries(key(phoneE164));
    Object salt = fields.get("salt");
    Object hash = fields.get("hash");
    if (salt == null || hash == null) {
      // Missing or half-written (a counter that outlived the code): treat as no code.
      if (!fields.isEmpty()) {
        redis.delete(key(phoneE164));
      }
      return Optional.empty();
    }
    Object attempts = fields.get("attempts");
    return Optional.of(
        new Otp(
            salt.toString(),
            hash.toString(),
            attempts == null ? 0 : Integer.parseInt(attempts.toString())));
  }

  @Override
  public int incrementAttempts(String phoneE164) {
    Long attempts = redis.opsForHash().increment(key(phoneE164), "attempts", 1);
    return attempts == null ? 1 : attempts.intValue();
  }

  @Override
  public boolean delete(String phoneE164) {
    return Boolean.TRUE.equals(redis.delete(key(phoneE164)));
  }
}
