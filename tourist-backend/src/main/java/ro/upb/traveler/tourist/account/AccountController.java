package ro.upb.traveler.tourist.account;

import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** DELETE /me: the tourist asks for the deletion of the account and all its data (AC-43). */
@RestController
class AccountController {

  private final AccountService accounts;

  AccountController(AccountService accounts) {
    this.accounts = accounts;
  }

  /**
   * 202 {@code {"deletionScheduledFor": instant}}: the account is deactivated now, so the app is
   * signed out, and the data is deleted by a job after the grace period.
   */
  @DeleteMapping("/me")
  ResponseEntity<Map<String, Instant>> delete(CurrentUser user) {
    Instant scheduledFor = accounts.requestDeletion(user.id());
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(Map.of("deletionScheduledFor", scheduledFor));
  }
}
