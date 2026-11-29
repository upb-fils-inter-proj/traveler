package ro.upb.traveler.admin.reward;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Body of POST /admin/rewards/{id}/assignments. */
public record AssignmentsInput(
    @NotNull @NotEmpty @Size(max = 100) List<@NotNull UUID> partnerIds) {}
