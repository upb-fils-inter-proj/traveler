package ro.upb.traveler.admin.reward;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Body of PUT /admin/rewards/{id}/status. */
public record RewardStatusInput(
    @NotNull @Pattern(regexp = "active|deactivated", message = "must be active or deactivated")
        String status) {}
