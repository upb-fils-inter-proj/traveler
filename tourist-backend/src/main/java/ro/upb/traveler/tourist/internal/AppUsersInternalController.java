package ro.upb.traveler.tourist.internal;

import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.account.AccountPage;
import ro.upb.traveler.tourist.account.AccountService;
import ro.upb.traveler.tourist.account.AccountSummary;
import ro.upb.traveler.tourist.internalapi.AppUsersApi;
import ro.upb.traveler.tourist.internalapi.model.AppUserPage;
import ro.upb.traveler.tourist.internalapi.model.AppUserSummary;

/**
 * Operations of AppUsersApi in api/tourist-internal-api.yaml (US-10: tourist accounts), called by
 * the admin backend. The calls change a status only, so repeating one is safe and the optional
 * Idempotency-Key header is not needed. Nothing personal is logged.
 */
@RestController
public class AppUsersInternalController implements AppUsersApi {

  private final AccountService accounts;

  AppUsersInternalController(AccountService accounts) {
    this.accounts = accounts;
  }

  @Override
  public ResponseEntity<AppUserPage> listAppUsers(String query, Integer page, Integer size) {
    AccountPage result = accounts.list(query, page, size);
    return ResponseEntity.ok(
        new AppUserPage(
            result.items().stream().map(AppUsersInternalController::toModel).toList(),
            result.page(),
            result.size(),
            result.totalItems(),
            result.totalPages()));
  }

  @Override
  public ResponseEntity<AppUserSummary> deactivateAppUser(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(
        toModel(accounts.deactivate(id).orElseThrow(() -> new AppUserNotFoundException(id))));
  }

  @Override
  public ResponseEntity<AppUserSummary> reactivateAppUser(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(
        toModel(accounts.reactivate(id).orElseThrow(() -> new AppUserNotFoundException(id))));
  }

  private static AppUserSummary toModel(AccountSummary account) {
    return new AppUserSummary(
        account.id(),
        AppUserSummary.StatusEnum.fromValue(account.status()),
        account.createdAt().atOffset(ZoneOffset.UTC),
        account.lastLoginAt() == null ? null : account.lastLoginAt().atOffset(ZoneOffset.UTC),
        account.firstName(),
        account.lastName(),
        account.phoneMasked());
  }
}
