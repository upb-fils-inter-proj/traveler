package ro.upb.traveler.tourist.location;

import java.time.Clock;
import java.time.Duration;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * P4: deletes {@code locations} rows older than 30 days, in batches so the table is never locked
 * for long. ShedLock makes only one instance run it.
 */
@Component
public class LocationCleanup {

  private static final Logger log = LoggerFactory.getLogger(LocationCleanup.class);

  private final LocationRepository repository;
  private final Clock clock;
  private final Duration retention;
  private final int batchSize;

  LocationCleanup(
      LocationRepository repository,
      Clock clock,
      @Value("${traveler.location.cleanup.retention-days:30}") int retentionDays,
      @Value("${traveler.location.cleanup.batch-size:10000}") int batchSize) {
    this.repository = repository;
    this.clock = clock;
    this.retention = Duration.ofDays(retentionDays);
    this.batchSize = batchSize;
  }

  @Scheduled(
      cron = "${traveler.location.cleanup.cron:0 30 3 * * *}",
      zone = "${traveler.location.cleanup.zone:Europe/Bucharest}")
  @SchedulerLock(name = "locations-cleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
  public void scheduled() {
    int deleted = deleteExpired();
    log.info("Location cleanup deleted {} rows", deleted);
  }

  /** Returns the number of rows deleted. */
  public int deleteExpired() {
    var cutoff = clock.instant().minus(retention);
    int total = 0;
    int deleted;
    do {
      deleted = repository.deleteOlderThan(cutoff, batchSize);
      total += deleted;
    } while (deleted == batchSize);
    return total;
  }
}
