package ro.upb.traveler.admin.staff;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Body of POST /admin/staff. {@code partnerId} is the store of a partner or partner admin account:
 * required for those two roles, and not allowed for the others.
 */
public record CreateStaffInput(
    @NotBlank
        @Size(max = 254)
        @Pattern(regexp = "[^@\\s]+@[^@\\s]+\\.[^@\\s]+", message = "must be a valid email address")
        String email,
    @NotBlank @Size(max = 120) String name,
    @NotNull @Pattern(regexp = RoleInput.ROLES, message = RoleInput.ROLES_MESSAGE) String role,
    UUID partnerId) {}
