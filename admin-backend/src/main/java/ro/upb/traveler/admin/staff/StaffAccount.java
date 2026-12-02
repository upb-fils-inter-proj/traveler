package ro.upb.traveler.admin.staff;

import java.time.Instant;
import java.util.UUID;
import ro.upb.traveler.admin.security.StaffUser;

/**
 * A row of staff_users. The display name lives in authentik, not here. {@code partnerId} is the
 * store of a partner or partner admin account.
 */
public record StaffAccount(
    UUID id,
    String issuer,
    String subject,
    String email,
    String role,
    String status,
    UUID partnerId,
    Instant createdAt,
    Instant lastLoginAt) {

  public static final String ACTIVE = "active";
  public static final String DEACTIVATED = "deactivated";

  public boolean active() {
    return ACTIVE.equals(status);
  }

  /**
   * City Administrators, Traveler Administration and partner admins must use two-factor
   * authentication; plain partners do not.
   */
  public boolean twoFactorRequired() {
    return !StaffUser.PARTNER.equals(role);
  }

  public StaffAccount withRole(String newRole, UUID newPartnerId) {
    return new StaffAccount(
        id, issuer, subject, email, newRole, status, newPartnerId, createdAt, lastLoginAt);
  }

  public StaffAccount withStatus(String newStatus) {
    return new StaffAccount(
        id, issuer, subject, email, role, newStatus, partnerId, createdAt, lastLoginAt);
  }
}
