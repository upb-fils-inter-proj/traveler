package ro.upb.traveler.admin.security;

import java.util.UUID;

/**
 * An active row of staff_users. The role is assigned by Traveler Administration. {@code partnerId}
 * is the store of a partner or partner admin account (null for every other role, and for a partner
 * account that has no store yet).
 */
public record StaffUser(UUID id, String email, String role, UUID partnerId) {

  public static final String PARTNER = "partner";
  public static final String PARTNER_ADMIN = "partner_admin";
  public static final String CITY_ADMIN = "city_admin";
  public static final String TRAVELER_ADMIN = "traveler_admin";

  public StaffUser(UUID id, String email, String role) {
    this(id, email, role, null);
  }

  /** A partner or a partner admin: the roles that belong to one store. */
  public static boolean isPartnerRole(String role) {
    return PARTNER.equals(role) || PARTNER_ADMIN.equals(role);
  }
}
