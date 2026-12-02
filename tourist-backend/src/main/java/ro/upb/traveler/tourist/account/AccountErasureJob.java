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
 * <p>The identity at authentik (name, email, login) is deleted after the row: the subject goes into
 * {@code pending_identity_deletions} in the same statement that deletes the row, and the job asks
 * the admin backend (which owns the authentik token) to delete the user, then forgets the subject.
 * If the admin backend or authentik is down the subject stays and every run tries again; a subject
 * that has waited longer than {@code identity-deletion-warn-after} is logged as a warning. Nothing
 * is deleted earlier than the grace period allows.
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
  private final IdentityEraser identities;
  private final AccountProperties properties;
  private final Clock clock;

  AccountErasureJob(
      AccountRepository accounts,
      ExportStorage storage,
      AuthService auth,
      IdentityEraser identities,
      AccountProperties properties,
      Clock clock) {
    this.accounts = accounts;
    this.storage = storage;
    this.auth = auth;
    this.identities = identities;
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
    int identitiesDeleted = deletePendingIdentities();
    if (identitiesDeleted > 0) {
      log.info("Deleted {} identities at the identity provider", identitiesDeleted);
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

  /**
   * Asks the admin backend to delete the authentik identity of every erased account that is still
   * pending. A subject is forgotten only after the deletion succeeded (or was refused for good); a
   * failure keeps it for the next run. Returns how many identities were deleted.
   */
  public int deletePendingIdentities() {
    Instant warnBefore = clock.instant().minus(properties.identityDeletionWarnAfter());
    int deleted = 0;
    for (AccountRepository.PendingIdentity pending : accounts.pendingIdentities()) {
      try {
        if (identities.delete(pending.subject()) == IdentityEraser.Result.DELETED) {
          deleted++;
        } else {
          log.error("The identity of an erased account can not be deleted and is not retried");
        }
        accounts.forgetIdentity(pending.subject());
      } catch (RuntimeException e) {
        log.warn(
            "The identity of an erased account was not deleted yet, queued since {}: {}",
            pending.queuedAt(),
            e.getClass().getSimpleName());
      }
      if (pending.queuedAt().isBefore(warnBefore)) {
        log.warn(
            "An identity deletion has been pending since {}: it must be done within 30 days of the"
                + " request",
            pending.queuedAt());
      }
    }
    return deleted;
  }
}
