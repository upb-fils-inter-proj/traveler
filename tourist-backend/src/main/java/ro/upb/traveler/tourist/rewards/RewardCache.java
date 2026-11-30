package ro.upb.traveler.tourist.rewards;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis copies of the rewards: {@code cache:rewards} lives 60 seconds, {@code cache:rewards:last}
 * never expires and is the fallback while the admin backend is down. When Redis cannot be reached
 * every method logs a warning and acts as a miss.
 */
@Component
class RewardCache {

  static final Duration TTL = Duration.ofSeconds(60);
  static final String FRESH_KEY = "cache:rewards";
  static final String LAST_KEY = "cache:rewards:last";

  private static final Logger log = LoggerFactory.getLogger(RewardCache.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper objectMapper;

  RewardCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
    this.redis = redis;
    this.objectMapper = objectMapper;
  }

  /** The copy younger than 60 seconds. */
  Optional<RewardCatalog> fresh() {
    return read(FRESH_KEY);
  }

  /** The last copy ever received, however old. */
  Optional<RewardCatalog> last() {
    return read(LAST_KEY);
  }

  /** Stores a new copy, as fresh (60 s) and as last (no expiry). */
  void put(RewardCatalog catalog) {
    try {
      String json = objectMapper.writeValueAsString(catalog);
      redis.opsForValue().set(FRESH_KEY, json, TTL);
      redis.opsForValue().set(LAST_KEY, json);
    } catch (JsonProcessingException | RuntimeException e) {
      warn(e);
    }
  }

  private Optional<RewardCatalog> read(String key) {
    try {
      String json = redis.opsForValue().get(key);
      return json == null
          ? Optional.empty()
          : Optional.of(objectMapper.readValue(json, RewardCatalog.class));
    } catch (JsonProcessingException | RuntimeException e) {
      warn(e);
      return Optional.empty();
    }
  }

  private static void warn(Exception e) {
    log.warn("Redis is not available for the reward cache: {}", e.toString());
  }
}
