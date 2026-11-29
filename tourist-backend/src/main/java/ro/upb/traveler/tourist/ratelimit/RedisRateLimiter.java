package ro.upb.traveler.tourist.ratelimit;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fixed-window rate limiter in Redis. The first call for a key starts a window of the given length,
 * every call counts, and calls above the limit are refused until the window ends. A fixed window is
 * simple and cheap; its weakness is that a client can use the limit at the end of one window and
 * again at the start of the next.
 *
 * <p>It does not fall back when Redis is down: the exception reaches the caller, so a limit is
 * never silently skipped.
 */
@Component
public class RedisRateLimiter {

  /**
   * @param retryAfterSeconds when a refused caller may try again, 0 when allowed
   */
  public record Decision(boolean allowed, long retryAfterSeconds) {}

  private final StringRedisTemplate redis;

  public RedisRateLimiter(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /** Counts one use of {@code key} and tells whether it is within {@code limit} per window. */
  public Decision tryAcquire(String key, int limit, Duration window) {
    Long count = redis.opsForValue().increment(key);
    if (count == null) {
      throw new IllegalStateException("Redis returned no counter for " + key);
    }
    if (count == 1) {
      redis.expire(key, window);
    }
    if (count <= limit) {
      return new Decision(true, 0);
    }
    Long remaining = redis.getExpire(key, java.util.concurrent.TimeUnit.SECONDS);
    if (remaining == null || remaining < 0) {
      // The counter has no expiry (the first call died between INCR and EXPIRE): repair it, or
      // the key would block the caller forever.
      redis.expire(key, window);
      remaining = window.toSeconds();
    }
    return new Decision(false, Math.max(1, remaining));
  }
}
