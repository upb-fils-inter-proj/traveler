package ro.upb.traveler.admin.staff;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record StatusInput(
    @NotNull @Pattern(regexp = "active|deactivated", message = "must be active or deactivated")
        String status) {}
