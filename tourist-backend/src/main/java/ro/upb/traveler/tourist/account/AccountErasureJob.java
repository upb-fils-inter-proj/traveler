package ro.upb.traveler.tourist.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.auth.AuthService;

/**
 * P6, account erasure: once a day deletes the accounts whose owner asked for their deletion longer
 * ago than {@code traveler.account.deletion-grace-period} (7 days by default, always less than 30,
 * AC-43). The row of app_users goes, and every table that references it (profile, device tokens,
 * routes and stops, claims, locations, vouchers, points ledger, export requests) deletes its rows
 * through the foreign keys' cascades. The export files of the account are deleted from the object
 * storage first. The events of the outbox stay: they carry no user identity. If the storage cannot
 * be reached the account is kept and the next run tries again, so no file is left behind.
 *
 * <p>The account of an export that is running is skipped until the export is finished (or counted
 * as lost after 10 minutes). Logs hold counts and account ids only.
 */
@Component
public class AccountErasureJob {

  private static final Duration EXPORT_RUNNING_FOR = Duration.ofMinutes(10);
  private static final Logger log = LoggerFactory.getLogger(AccountErasureJob.class);

  private final AccountRepository accounts;
  private final ExportStorage storage;
  private final AuthService auth;
  private final AccountProperties properties;
  private final Clock clock;

  AccountErasureJob(
      AccountRepository accounts,
      ExportStorage storage,
      AuthService auth,
      AccountProperties properties,
      Clock clock) {
    this.accounts = accounts;
    this.storage = storage;
    this.auth = auth;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(cron = "${traveler.account.erasure-cron:0 30 3 * * *}", zone = "UTC")
  @SchedulerLock(name = "account-erasure", lockAtMostFor = "PT1H", lockAtLeastFor = "PT1M")
  public void scheduled() {
    int erased = eraseDue();
    if (erased > 0) {
      log.info("Erased {} accounts", erased);
    }
  }

  /**
   * Deletes the accounts that are due. Returns how many were deleted; an account that fails is
   * logged and left for the next run.
   */
  public int eraseDue() {
    Instant now = clock.instant();
    int erased = 0;
    for (UUID id :
        accounts.findDueForErasure(
            now.minus(properties.deletionGracePeriod()), now.minus(EXPORT_RUNNING_FOR))) {
      try {
        if (accounts.hasExports(id)) {
          storage.deletePrefix(ExportStorage.prefix(id));
        }
        // The cache entries are found through the row, so they go before it.
        auth.evictStatus(id);
        if (accounts.erase(id)) {
          erased++;
        }
      } catch (RuntimeException e) {
        log.warn("Account {} was not erased: {}", id, e.getClass().getSimpleName());
      }
    }
    return erased;
  }
}
