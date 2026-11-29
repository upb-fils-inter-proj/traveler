package ro.upb.traveler.tourist.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import ro.upb.traveler.tourist.ratelimit.RedisRateLimiter.Decision;

class RedisRateLimiterTest {

  private static final Duration HOUR = Duration.ofHours(1);

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

  @SuppressWarnings("unchecked")
  private final ValueOperations<String, String> values = mock(ValueOperations.class);

  private final RedisRateLimiter limiter = new RedisRateLimiter(redis);

  RedisRateLimiterTest() {
    given(redis.opsForValue()).willReturn(values);
  }

  @Test
  void theFirstCallStartsTheWindow() {
    given(values.increment("k")).willReturn(1L);

    assertThat(limiter.tryAcquire("k", 5, HOUR)).isEqualTo(new Decision(true, 0));

    verify(redis).expire("k", HOUR);
  }

  @Test
  void laterCallsInsideTheLimitDoNotMoveTheWindow() {
    given(values.increment("k")).willReturn(5L);

    assertThat(limiter.tryAcquire("k", 5, HOUR).allowed()).isTrue();

    verify(redis, never()).expire(any(), any(Duration.class));
  }

  @Test
  void theCallAboveTheLimitIsRefusedWithTheRestOfTheWindow() {
    given(values.increment("k")).willReturn(6L);
    given(redis.getExpire("k", TimeUnit.SECONDS)).willReturn(1234L);

    Decision decision = limiter.tryAcquire("k", 5, HOUR);

    assertThat(decision).isEqualTo(new Decision(false, 1234));
    verify(redis, never()).expire(any(), any(Duration.class));
  }

  @Test
  void retryAfterIsAtLeastOneSecond() {
    given(values.increment("k")).willReturn(6L);
    given(redis.getExpire("k", TimeUnit.SECONDS)).willReturn(0L);

    assertThat(limiter.tryAcquire("k", 5, HOUR).retryAfterSeconds()).isEqualTo(1);
  }

  @Test
  void aCounterWithoutExpiryIsRepairedSoItCannotBlockForever() {
    given(values.increment("k")).willReturn(9L);
    given(redis.getExpire("k", TimeUnit.SECONDS)).willReturn(-1L);

    Decision decision = limiter.tryAcquire("k", 5, HOUR);

    assertThat(decision).isEqualTo(new Decision(false, 3600));
    verify(redis).expire("k", HOUR);
  }

  @Test
  void aWindowOfAnotherLengthIsUsedAsGiven() {
    given(values.increment("k")).willReturn(1L);

    limiter.tryAcquire("k", 10, Duration.ofMinutes(1));

    verify(redis).expire("k", Duration.ofMinutes(1));
  }
}
