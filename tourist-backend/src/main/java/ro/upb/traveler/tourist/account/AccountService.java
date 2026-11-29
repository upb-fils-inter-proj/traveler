package ro.upb.traveler.tourist.account;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.auth.AuthService;

/**
 * Status changes of tourist accounts: deactivation and reactivation by Traveler Administration
 * (internal API), and the deletion a tourist asks for (DELETE /me). Every change is written to the
 * database first and the cached status is dropped after it, so the next request of the account
 * reads the new status; a session that was cached ends at the latest after the 60 seconds of the
 * cache (AC: within 1 minute).
 *
 * <p>Logs contain account ids only, never names, phone numbers or tokens.
 *
 * <p>TODO(authentik): the refresh tokens of the account are not revoked here. This backend has no
 * authentik API token, and a refresh token cannot be used to get past the status check anyway: it
 * only gives a new access token, and every request (and POST /auth/session) of a deactivated
 * account is refused with 403. See the README, "Refresh tokens after a deactivation".
 */
@Service
public class AccountService {

  private static final Logger log = LoggerFactory.getLogger(AccountService.class);

  private final AccountRepository accounts;
  private final AuthService auth;
  private final AccountProperties properties;

  AccountService(AccountRepository accounts, AuthService auth, AccountProperties properties) {
    this.accounts = accounts;
    this.auth = auth;
    this.properties = properties;
  }

  /** Searches by part of the first name, the last name or the id. Size is 1 to 100. */
  public AccountPage list(String query, int page, int size) {
    return accounts.list(query, page, size);
  }

  /** Deactivates the account; idempotent. Empty when there is no such account. */
  public Optional<AccountSummary> deactivate(UUID id) {
    if (accounts.find(id).isEmpty()) {
      return Optional.empty();
    }
    accounts.deactivate(id);
    auth.evictStatus(id);
    log.info("Account {} deactivated", id);
    return accounts.find(id);
  }

  /**
   * Reactivates the account; idempotent. An account that is waiting for its deletion stays
   * deactivated. Empty when there is no such account.
   */
  public Optional<AccountSummary> reactivate(UUID id) {
    if (accounts.find(id).isEmpty()) {
      return Optional.empty();
    }
    accounts.reactivate(id);
    auth.evictStatus(id);
    log.info("Account {} reactivation requested", id);
    return accounts.find(id);
  }

  /**
   * The tourist asks for the deletion of the account and all its data: it is deactivated at once
   * and the erasure job deletes it after the grace period. Asking again keeps the first time.
   *
   * @return when the erasure job may delete the account, at the earliest
   */
  public Instant requestDeletion(UUID userId) {
    Instant requestedAt =
        accounts.requestDeletion(userId).orElseThrow(() -> new IllegalStateException("no account"));
    auth.evictStatus(userId);
    log.info("Account {} asked for its deletion", userId);
    return requestedAt.plus(properties.deletionGracePeriod());
  }
}
