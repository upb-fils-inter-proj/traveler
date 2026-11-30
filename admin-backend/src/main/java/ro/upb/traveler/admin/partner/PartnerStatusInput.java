package ro.upb.traveler.admin.partner;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Body of PUT /admin/partners/{id}/status. */
record PartnerStatusInput(
    @NotNull @Pattern(regexp = "active|deactivated", message = "must be active or deactivated")
        String status) {}
