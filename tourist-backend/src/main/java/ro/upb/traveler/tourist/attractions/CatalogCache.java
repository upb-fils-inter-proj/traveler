package ro.upb.traveler.tourist.attractions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis copies of the catalogue, one per language: {@code cache:attractions:{lang}} lives 60
 * seconds, {@code cache:attractions:last:{lang}} never expires and is the fallback while the admin
 * backend is down. When Redis cannot be reached every method logs a warning and acts as a miss.
 */
@Component
class CatalogCache {

  static final Duration TTL = Duration.ofSeconds(60);

  private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper objectMapper;

  CatalogCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
    this.redis = redis;
    this.objectMapper = objectMapper;
  }

  static String freshKey(Language language) {
    return "cache:attractions:" + language.code();
  }

  static String lastKey(Language language) {
    return "cache:attractions:last:" + language.code();
  }

  /** The copy younger than 60 seconds. */
  Optional<Catalog> fresh(Language language) {
    return read(freshKey(language));
  }

  /** The last copy ever received, however old. */
  Optional<Catalog> last(Language language) {
    return read(lastKey(language));
  }

  /** Stores a new copy of every language, as fresh (60 s) and as last (no expiry). */
  void put(Map<Language, Catalog> catalogs) {
    try {
      for (Map.Entry<Language, Catalog> entry : catalogs.entrySet()) {
        String json = objectMapper.writeValueAsString(entry.getValue());
        redis.opsForValue().set(freshKey(entry.getKey()), json, TTL);
        redis.opsForValue().set(lastKey(entry.getKey()), json);
      }
    } catch (JsonProcessingException | RuntimeException e) {
      warn(e);
    }
  }

  /**
   * Drops the fresh copies, so the next read asks the admin backend. The last copies stay as the
   * fallback while the admin backend is down.
   */
  void evictFresh() {
    try {
      for (Language language : Language.values()) {
        redis.delete(freshKey(language));
      }
    } catch (RuntimeException e) {
      warn(e);
    }
  }

  private Optional<Catalog> read(String key) {
    try {
      String json = redis.opsForValue().get(key);
      return json == null
          ? Optional.empty()
          : Optional.of(objectMapper.readValue(json, Catalog.class));
    } catch (JsonProcessingException | RuntimeException e) {
      warn(e);
      return Optional.empty();
    }
  }

  private static void warn(Exception e) {
    log.warn("Redis is not available for the attraction cache: {}", e.toString());
  }
}
