package ro.upb.traveler.tourist.location;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Position reports of tourists.
 *
 * <ul>
 *   <li>{@code pos:{userId}}: the latest position as JSON, expires after 10 minutes. Best effort.
 *   <li>{@code pos-hist:{userId}}: the time (epoch millis) of the last history row, expires after 1
 *       minute. Lets the service skip the database almost always.
 *   <li>{@code pos-rate:{userId}:{second}}: counter that limits bursts.
 *   <li>table {@code locations}: at most one row per user per minute.
 * </ul>
 *
 * Redis is never required: when it fails a warning is logged and the database decides.
 */
@Service
public class LocationService {

  static final Duration LATEST_TTL = Duration.ofMinutes(10);
  static final Duration HISTORY_INTERVAL = Duration.ofMinutes(1);
  static final Duration MAX_FUTURE = Duration.ofMinutes(2);
  static final Duration MAX_AGE = Duration.ofMinutes(10);
  static final int MAX_FIXES_PER_SECOND = 2;

  private static final Logger log = LoggerFactory.getLogger(LocationService.class);

  private final StringRedisTemplate redis;
  private final LocationRepository repository;
  private final ObjectMapper json;
  private final Clock clock;

  LocationService(
      StringRedisTemplate redis, LocationRepository repository, ObjectMapper json, Clock clock) {
    this.redis = redis;
    this.repository = repository;
    this.json = json;
    this.clock = clock;
  }

  static String latestKey(UUID userId) {
    return "pos:" + userId;
  }

  static String historyKey(UUID userId) {
    return "pos-hist:" + userId;
  }

  static String rateKey(UUID userId, long epochSecond) {
    return "pos-rate:" + userId + ":" + epochSecond;
  }

  /**
   * Stores a fix. Throws {@link InvalidLocationException} when {@code recordedAt} is more than 2
   * minutes in the future or more than 10 minutes old (the request is rejected, not clamped, so a
   * wrong device clock is noticed), and {@link TooManyLocationsException} above 2 fixes per second.
   */
  public void reportLocation(UUID userId, LocationDto dto) {
    Instant now = clock.instant();
    Instant recordedAt = dto.recordedAt() == null ? now : dto.recordedAt();
    if (recordedAt.isAfter(now.plus(MAX_FUTURE))) {
      throw new InvalidLocationException("recordedAt is more than 2 minutes in the future.");
    }
    if (recordedAt.isBefore(now.minus(MAX_AGE))) {
      throw new InvalidLocationException("recordedAt is more than 10 minutes old.");
    }
    checkRate(userId, now);

    LatestPosition fix = new LatestPosition(dto.lat(), dto.lon(), dto.accuracyM(), recordedAt);
    if (historyDue(userId, now)) {
      repository.save(userId, fix);
      remember(historyKey(userId), Long.toString(now.toEpochMilli()), HISTORY_INTERVAL);
    }
    storeLatest(userId, fix);
  }

  /** The last position of the user, empty when none was reported in the last 10 minutes. */
  public Optional<LatestPosition> latestPosition(UUID userId) {
    try {
      String value = redis.opsForValue().get(latestKey(userId));
      if (value == null) {
        return Optional.empty();
      }
      Stored stored = json.readValue(value, Stored.class);
      return Optional.of(
          new LatestPosition(
              stored.lat(), stored.lon(), stored.accuracyM(), Instant.parse(stored.recordedAt())));
    } catch (RuntimeException | JsonProcessingException e) {
      warn("read the latest position", e);
      return Optional.empty();
    }
  }

  private void checkRate(UUID userId, Instant now) {
    try {
      String key = rateKey(userId, now.getEpochSecond());
      Long count = redis.opsForValue().increment(key);
      if (count != null && count == 1) {
        redis.expire(key, Duration.ofSeconds(2));
      }
      if (count != null && count > MAX_FIXES_PER_SECOND) {
        throw new TooManyLocationsException();
      }
    } catch (TooManyLocationsException e) {
      throw e;
    } catch (RuntimeException e) {
      warn("limit the rate", e);
    }
  }

  /**
   * True when the newest history row is older than a minute. The Redis marker answers when it is
   * present; on a miss (or when Redis fails) the database is asked, so a Redis restart does not
   * produce extra rows.
   */
  private boolean historyDue(UUID userId, Instant now) {
    try {
      String last = redis.opsForValue().get(historyKey(userId));
      if (last != null) {
        return !Instant.ofEpochMilli(Long.parseLong(last)).plus(HISTORY_INTERVAL).isAfter(now);
      }
    } catch (RuntimeException e) {
      warn("read the history marker", e);
    }
    Optional<Instant> newest = repository.newestRecordedAt(userId);
    if (newest.isPresent() && newest.get().plus(HISTORY_INTERVAL).isAfter(now)) {
      remember(historyKey(userId), Long.toString(newest.get().toEpochMilli()), HISTORY_INTERVAL);
      return false;
    }
    return true;
  }

  private void storeLatest(UUID userId, LatestPosition fix) {
    try {
      String value =
          json.writeValueAsString(
              new Stored(fix.lat(), fix.lon(), fix.accuracyM(), fix.recordedAt().toString()));
      redis.opsForValue().set(latestKey(userId), value, LATEST_TTL);
    } catch (RuntimeException | JsonProcessingException e) {
      warn("store the latest position", e);
    }
  }

  private void remember(String key, String value, Duration ttl) {
    try {
      redis.opsForValue().set(key, value, ttl);
    } catch (RuntimeException e) {
      warn("store the history marker", e);
    }
  }

  private static void warn(String action, Exception e) {
    log.warn("Redis is not available, could not {}: {}", action, e.toString());
  }

  private record Stored(double lat, double lon, float accuracyM, String recordedAt) {}
}
