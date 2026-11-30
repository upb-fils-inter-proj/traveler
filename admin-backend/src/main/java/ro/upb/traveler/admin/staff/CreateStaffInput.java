package ro.upb.traveler.admin.staff;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateStaffInput(
    @NotBlank
        @Size(max = 254)
        @Pattern(regexp = "[^@\\s]+@[^@\\s]+\\.[^@\\s]+", message = "must be a valid email address")
        String email,
    @NotBlank @Size(max = 120) String name,
    @NotNull
        @Pattern(
            regexp = RoleInput.ROLES,
            message = "must be partner, city_admin or traveler_admin")
        String role) {}
