package ro.upb.traveler.tourist.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * P5, data export: every 5 seconds takes the queued rows of {@code data_exports}, builds the JSON
 * document of each tourist ({@link ExportBuilder}), stores it as {@code
 * exports/{userId}/{exportId}.json} in the object storage and marks the row ready for {@code
 * traveler.account.export-retention} (7 days). A failed export is queued again and fails for good
 * after 3 attempts. An export that has been running for more than 10 minutes (the instance died) is
 * queued again. ShedLock makes only one instance run it.
 *
 * <p>The AC allows 30 days; this job answers within seconds. Logs name the export, never the data.
 */
@Component
public class ExportJob {

  static final int MAX_ATTEMPTS = 3;
  static final Duration LOCATION_WINDOW = Duration.ofDays(30);
  private static final Duration STALE_AFTER = Duration.ofMinutes(10);
  private static final int BATCH = 5;

  private static final Logger log = LoggerFactory.getLogger(ExportJob.class);

  private final ExportRepository exports;
  private final ExportDataRepository data;
  private final ExportBuilder builder;
  private final ExportStorage storage;
  private final AccountProperties properties;
  private final Clock clock;

  ExportJob(
      ExportRepository exports,
      ExportDataRepository data,
      ObjectMapper json,
      ExportStorage storage,
      AccountProperties properties,
      Clock clock) {
    this.exports = exports;
    this.data = data;
    this.builder = new ExportBuilder(json);
    this.storage = storage;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${traveler.export.interval:5s}")
  @SchedulerLock(name = "data-export", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1S")
  public void scheduled() {
    int done = processQueued();
    if (done > 0) {
      log.debug("Data export job finished {} exports", done);
    }
  }

  /** Runs one round. Returns how many exports are ready after it. */
  public int processQueued() {
    exports.requeueStale(clock.instant().minus(STALE_AFTER));
    int ready = 0;
    for (ExportRow export : exports.claimQueued(BATCH)) {
      try {
        Instant now = clock.instant();
        var content =
            builder.build(data.load(export.userId(), now.minus(LOCATION_WINDOW)), export.id(), now);
        String key = ExportStorage.key(export.userId(), export.id());
        storage.put(key, content);
        exports.markReady(export.id(), key, now, now.plus(properties.exportRetention()));
        ready++;
      } catch (RuntimeException e) {
        exports.markFailedAttempt(export.id(), MAX_ATTEMPTS);
        log.warn("Data export {} failed: {}", export.id(), e.getClass().getSimpleName());
      }
    }
    return ready;
  }
}
