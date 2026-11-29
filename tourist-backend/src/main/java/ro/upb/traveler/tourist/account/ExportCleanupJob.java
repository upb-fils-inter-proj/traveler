package ro.upb.traveler.tourist.account;

import java.time.Clock;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every hour deletes the files of the expired exports from the object storage and their rows, and
 * the rows of exports that failed more than the retention ago. If the storage cannot be reached the
 * row stays and the next run tries again.
 */
@Component
public class ExportCleanupJob {

  private static final Logger log = LoggerFactory.getLogger(ExportCleanupJob.class);

  private final ExportRepository exports;
  private final ExportStorage storage;
  private final AccountProperties properties;
  private final Clock clock;

  ExportCleanupJob(
      ExportRepository exports, ExportStorage storage, AccountProperties properties, Clock clock) {
    this.exports = exports;
    this.storage = storage;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(cron = "${traveler.export.cleanup-cron:0 10 * * * *}", zone = "UTC")
  @SchedulerLock(name = "data-export-cleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
  public void scheduled() {
    int deleted = deleteExpired();
    if (deleted > 0) {
      log.info("Deleted {} expired data exports", deleted);
    }
  }

  /** Returns how many exports were deleted. */
  public int deleteExpired() {
    Instant now = clock.instant();
    int deleted = 0;
    for (ExportRow export : exports.findToClean(now, now.minus(properties.exportRetention()))) {
      try {
        if (export.fileKey() != null) {
          storage.delete(export.fileKey());
        }
        exports.delete(export.id());
        deleted++;
      } catch (RuntimeException e) {
        log.warn(
            "Expired export {} was not deleted: {}", export.id(), e.getClass().getSimpleName());
      }
    }
    return deleted;
  }
}
