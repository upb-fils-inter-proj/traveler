package ro.upb.traveler.admin.staff;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A staff account as the admin web app sees it. {@code name} is null when authentik has none;
 * {@code partnerId} and {@code storeName} are set for the partner roles.
 */
public record StaffAccountResponse(
    UUID id,
    String email,
    String name,
    String role,
    String status,
    boolean twoFactorRequired,
    UUID partnerId,
    String storeName,
    Instant createdAt,
    Instant lastLoginAt) {

  static StaffAccountResponse of(StaffAccount account, String name, String storeName) {
    return new StaffAccountResponse(
        account.id(),
        account.email(),
        name,
        account.role(),
        account.status(),
        account.twoFactorRequired(),
        account.partnerId(),
        storeName,
        account.createdAt(),
        account.lastLoginAt());
  }

  public record Page(List<StaffAccountResponse> items) {}

  /** The setup link is shown once; it is never stored or logged. */
  public record Created(StaffAccountResponse account, String setupLink) {}

  public record SetupLink(String setupLink) {}
}
