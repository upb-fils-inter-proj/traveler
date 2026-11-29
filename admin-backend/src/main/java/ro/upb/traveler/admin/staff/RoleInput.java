package ro.upb.traveler.admin.staff;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record RoleInput(
    @NotNull @Pattern(regexp = ROLES, message = "must be partner, city_admin or traveler_admin")
        String role) {

  static final String ROLES = "partner|city_admin|traveler_admin";
}
