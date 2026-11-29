package ro.upb.traveler.admin.testsupport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import ro.upb.traveler.admin.features.FeatureFlag;
import ro.upb.traveler.admin.features.FeatureFlagRepository;

/** A feature_flags table in memory, with the same rule for manual flags as the SQL one. */
public class InMemoryFeatureFlags implements FeatureFlagRepository {

  private final Map<String, FeatureFlag> rows = new LinkedHashMap<>();
  private final AtomicInteger reads = new AtomicInteger();
  private volatile boolean broken;
  private volatile Instant now = Instant.parse("2026-12-20T10:00:00Z");

  /** Sets a row as if somebody wrote it by hand in SQL. */
  public synchronized InMemoryFeatureFlags with(String key, boolean enabled, String reason) {
    rows.put(key, new FeatureFlag(key, enabled, reason, now));
    return this;
  }

  public synchronized void clear() {
    rows.clear();
  }

  /** Makes every read and write fail, like a database that is down. */
  public void breakDatabase(boolean broken) {
    this.broken = broken;
  }

  public int reads() {
    return reads.get();
  }

  public synchronized FeatureFlag row(String key) {
    return rows.get(key);
  }

  @Override
  public synchronized List<FeatureFlag> findAll() {
    reads.incrementAndGet();
    if (broken) {
      throw new IllegalStateException("database down");
    }
    return new ArrayList<>(rows.values());
  }

  @Override
  public synchronized boolean saveAutomatic(String key, boolean enabled, String reason) {
    if (broken) {
      throw new IllegalStateException("database down");
    }
    FeatureFlag existing = rows.get(key);
    if (existing != null && existing.isManual()) {
      return false;
    }
    rows.put(key, new FeatureFlag(key, enabled, reason, now));
    return true;
  }

  @Override
  public synchronized void saveManual(String key, boolean enabled, String reason) {
    rows.put(key, new FeatureFlag(key, enabled, reason, now));
  }

  @Override
  public synchronized void delete(String key) {
    rows.remove(key);
  }
}
