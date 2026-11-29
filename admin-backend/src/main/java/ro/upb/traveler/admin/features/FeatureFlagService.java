package ro.upb.traveler.admin.features;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Reads and updates the feature flags ({@code feature_flags}).
 *
 * <p>Reads are answered from memory: the table is read again at most every few seconds ({@code
 * traveler.features.cache-ttl}, 3 s), and only one request does it while the others get the copy
 * they already have. Every key has a flag; a key without a row is on. When the table cannot be read
 * the database is down, and every feature is reported as off ({@link #DATABASE_REASON}) until it
 * can be read again.
 */
@Service
public class FeatureFlagService {

  /** Reason of every flag while the database cannot be read. */
  public static final String DATABASE_REASON = "unavailable: database";

  private static final Logger log = LoggerFactory.getLogger(FeatureFlagService.class);

  private final FeatureFlagRepository repository;
  private final Clock clock;
  private final Duration ttl;
  private final Instant startedAt;
  private final ReentrantLock reloading = new ReentrantLock();
  private volatile Snapshot current;

  @Autowired
  FeatureFlagService(
      FeatureFlagRepository repository,
      ObjectProvider<Clock> clock,
      @Value("${traveler.features.cache-ttl:3s}") Duration ttl) {
    this(repository, clock.getIfAvailable(Clock::systemUTC), ttl);
  }

  public FeatureFlagService(FeatureFlagRepository repository, Clock clock, Duration ttl) {
    this.repository = repository;
    this.clock = clock;
    this.ttl = ttl;
    this.startedAt = clock.instant();
  }

  /** The flag of every feature, in the order of {@link Feature}. */
  public List<FeatureFlag> flags() {
    return snapshot().flags();
  }

  /** When the flags last changed (the start of this instance when they never did). */
  public Instant updatedAt() {
    return snapshot().updatedAt();
  }

  public boolean isEnabled(Feature feature) {
    return snapshot().flags().get(feature.ordinal()).enabled();
  }

  /**
   * Sets the flags the health monitor decides: the features in {@code disabled} off with their
   * reason, every other feature on. Flags set by hand are never touched, and a flag is only written
   * when it changes.
   *
   * @return the keys that were changed
   */
  public List<String> applyAutomatic(Map<Feature, String> disabled) {
    Map<String, FeatureFlag> stored = new HashMap<>();
    for (FeatureFlag flag : repository.findAll()) {
      stored.put(flag.key(), flag);
    }
    List<String> changed = new ArrayList<>();
    for (Feature feature : Feature.values()) {
      FeatureFlag existing = stored.get(feature.key());
      if (existing != null && existing.isManual()) {
        continue;
      }
      String reason = disabled.get(feature);
      boolean enabled = reason == null;
      boolean sameAsStored =
          existing == null
              ? enabled
              : existing.enabled() == enabled && Objects.equals(existing.reason(), reason);
      if (!sameAsStored && repository.saveAutomatic(feature.key(), enabled, reason)) {
        changed.add(feature.key());
      }
    }
    if (!changed.isEmpty()) {
      current = null;
    }
    return changed;
  }

  /**
   * Sets a flag by hand: on or off, with a note. The reason is stored as {@code manual: <note>},
   * and from then on the health monitor leaves the flag alone.
   */
  public void setManual(Feature feature, boolean enabled, String note) {
    String text = note == null || note.isBlank() ? "set by an administrator" : note.strip();
    repository.saveManual(feature.key(), enabled, FeatureFlag.MANUAL_PREFIX + " " + text);
    current = null;
  }

  /** Hands a flag back to the health monitor (removes its row). */
  public void release(Feature feature) {
    repository.delete(feature.key());
    current = null;
  }

  private Snapshot snapshot() {
    Snapshot snapshot = current;
    Instant now = clock.instant();
    if (snapshot == null) {
      reloading.lock();
      try {
        return current != null ? current : reload(now);
      } finally {
        reloading.unlock();
      }
    }
    if (snapshot.loadedAt().plus(ttl).isAfter(now)) {
      return snapshot;
    }
    if (reloading.tryLock()) {
      try {
        return reload(now);
      } finally {
        reloading.unlock();
      }
    }
    return snapshot;
  }

  private Snapshot reload(Instant now) {
    Snapshot loaded;
    try {
      loaded = Snapshot.of(repository.findAll(), now, startedAt);
    } catch (RuntimeException e) {
      if (current == null || !current.databaseDown()) {
        log.warn(
            "The feature flags cannot be read, reporting every feature as off: {}", e.toString());
      }
      loaded = Snapshot.databaseDown(now);
    }
    current = loaded;
    return loaded;
  }

  private record Snapshot(
      List<FeatureFlag> flags, Instant updatedAt, Instant loadedAt, boolean databaseDown) {

    static Snapshot of(List<FeatureFlag> rows, Instant loadedAt, Instant startedAt) {
      Map<String, FeatureFlag> byKey = new HashMap<>();
      rows.forEach(row -> byKey.put(row.key(), row));
      List<FeatureFlag> flags = new ArrayList<>();
      Instant updatedAt = startedAt;
      for (Feature feature : Feature.values()) {
        FeatureFlag row = byKey.get(feature.key());
        if (row == null) {
          flags.add(new FeatureFlag(feature.key(), true, null, startedAt));
        } else {
          flags.add(row);
          if (row.updatedAt().isAfter(updatedAt)) {
            updatedAt = row.updatedAt();
          }
        }
      }
      return new Snapshot(List.copyOf(flags), updatedAt, loadedAt, false);
    }

    static Snapshot databaseDown(Instant loadedAt) {
      List<FeatureFlag> flags = new ArrayList<>();
      for (Feature feature : Feature.values()) {
        flags.add(new FeatureFlag(feature.key(), false, DATABASE_REASON, loadedAt));
      }
      return new Snapshot(List.copyOf(flags), loadedAt, loadedAt, true);
    }
  }
}
