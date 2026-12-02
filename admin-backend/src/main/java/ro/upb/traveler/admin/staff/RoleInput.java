package ro.upb.traveler.admin.staff;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * Body of PUT /admin/staff/{id}/role. {@code partnerId} names the store when the account moves to a
 * partner role; an account that already has a store keeps it when it is left out.
 */
record RoleInput(
    @NotNull @Pattern(regexp = ROLES, message = ROLES_MESSAGE) String role, UUID partnerId) {

  static final String ROLES = "partner|partner_admin|city_admin|traveler_admin";
  static final String ROLES_MESSAGE =
      "must be partner, partner_admin, city_admin or traveler_admin";
}
