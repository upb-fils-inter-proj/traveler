package ro.upb.traveler.admin.staff;

import java.time.Instant;
import java.util.UUID;
import ro.upb.traveler.admin.security.StaffUser;

/** A row of staff_users. The display name lives in authentik, not here. */
public record StaffAccount(
    UUID id,
    String issuer,
    String subject,
    String email,
    String role,
    String status,
    Instant createdAt,
    Instant lastLoginAt) {

  public static final String ACTIVE = "active";
  public static final String DEACTIVATED = "deactivated";

  public boolean active() {
    return ACTIVE.equals(status);
  }

  /** City Administrators and Traveler Administration must use two-factor authentication. */
  public boolean twoFactorRequired() {
    return !StaffUser.PARTNER.equals(role);
  }

  public StaffAccount withRole(String newRole) {
    return new StaffAccount(id, issuer, subject, email, newRole, status, createdAt, lastLoginAt);
  }

  public StaffAccount withStatus(String newStatus) {
    return new StaffAccount(id, issuer, subject, email, role, newStatus, createdAt, lastLoginAt);
  }
}
