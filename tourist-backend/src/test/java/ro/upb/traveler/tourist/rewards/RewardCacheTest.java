package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class RewardCacheTest {

  @SuppressWarnings("unchecked")
  private final ValueOperations<String, String> values = mock(ValueOperations.class);

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

  @Test
  void theFreshCopyLivesHalfAMinuteAndTheLastCopyNeverExpires() {
    when(redis.opsForValue()).thenReturn(values);
    RewardCache cache = new RewardCache(redis, new ObjectMapper());

    cache.put(new RewardCatalog(4, List.of()));

    assertThat(RewardCache.TTL).isEqualTo(Duration.ofSeconds(30));
    verify(values)
        .set(
            ArgumentMatchers.eq(RewardCache.FRESH_KEY),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.eq(Duration.ofSeconds(30)));
    verify(values).set(ArgumentMatchers.eq(RewardCache.LAST_KEY), ArgumentMatchers.anyString());
  }
}
