package ro.upb.traveler.admin.tourist;

import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.model.AppUserPage;
import ro.upb.traveler.admin.touristclient.model.AppUserSummary;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * Tourist accounts for Traveler Administration. The accounts live in the tourist backend: this
 * service only asks it (the internal API, with a service token) and writes the audit row. The
 * tourist backend sets the status, drops the cached status so that access ends within 1 minute, and
 * keeps the account's data.
 *
 * <p>Nothing personal is written to the audit log or to the logs: the audit row of a status change
 * holds the account id and the new status only.
 */
@Service
public class TouristService {

  static final String ENTITY_TYPE = "tourist";
  static final String ACTION = "tourist.status";

  private static final Logger log = LoggerFactory.getLogger(TouristService.class);

  private final AppUsersApi appUsers;
  private final AuditLog audit;

  public TouristService(AppUsersApi appUsers, AuditLog audit) {
    this.appUsers = appUsers;
    this.audit = audit;
  }

  /** One page of accounts matching part of a name or the id; {@code query} may be null. */
  public TouristResponse.Page list(String query, int page, int size) {
    AppUserPage result = call(() -> appUsers.listAppUsers(blankToNull(query), page, size));
    return new TouristResponse.Page(
        result.getItems().stream().map(TouristService::toResponse).toList(),
        result.getPage(),
        result.getSize(),
        result.getTotalItems());
  }

  /** Deactivates the account; repeating it changes nothing. 404 when there is no such account. */
  public TouristResponse deactivate(UUID id, StaffUser actor) {
    AppUserSummary account = call(() -> appUsers.deactivateAppUser(id, null));
    audit(id, actor, account);
    return toResponse(account);
  }

  /** Reactivates the account; repeating it changes nothing. 404 when there is no such account. */
  public TouristResponse reactivate(UUID id, StaffUser actor) {
    AppUserSummary account = call(() -> appUsers.reactivateAppUser(id, null));
    audit(id, actor, account);
    return toResponse(account);
  }

  private void audit(UUID id, StaffUser actor, AppUserSummary account) {
    audit.record(
        actor.id(),
        ACTION,
        ENTITY_TYPE,
        id.toString(),
        Map.of("to", account.getStatus().getValue()));
  }

  /** Runs a call of the tourist backend: 404 stays 404, anything else that fails is a 502. */
  private static <T> T call(java.util.function.Supplier<T> call) {
    try {
      return call.get();
    } catch (RestClientResponseException e) {
      HttpStatusCode status = e.getStatusCode();
      if (status.isSameCodeAs(HttpStatus.NOT_FOUND)) {
        throw ApiErrors.notFound("TOURIST_NOT_FOUND", "There is no tourist with this id.");
      }
      log.warn("The tourist backend answered {} to an account request", status.value());
      throw unavailable();
    } catch (RestClientException e) {
      // No answer: connection refused, timeout, no service token.
      log.warn(
          "The tourist backend did not answer an account request: {}",
          e.getClass().getSimpleName());
      throw unavailable();
    }
  }

  private static RuntimeException unavailable() {
    return ApiErrors.of(HttpStatus.BAD_GATEWAY, "The tourist backend did not answer.");
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.trim();
  }

  private static TouristResponse toResponse(AppUserSummary account) {
    return new TouristResponse(
        account.getId(),
        account.getFirstName(),
        account.getLastName(),
        account.getPhoneMasked(),
        account.getStatus().getValue(),
        account.getCreatedAt().toInstant(),
        account.getLastLoginAt() == null ? null : account.getLastLoginAt().toInstant());
  }
}
