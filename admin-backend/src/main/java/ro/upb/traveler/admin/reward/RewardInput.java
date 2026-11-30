package ro.upb.traveler.admin.reward;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Body of PUT /admin/rewards/{id}. */
public record RewardInput(
    @NotBlank @Size(max = 120) String title,
    @NotBlank @Size(max = 2000) String description,
    @NotNull @Min(1) @Max(1_000_000) Integer pointCost,
    @NotNull @Min(1) @Max(3650) Integer voucherValidDays,
    Instant availableFrom,
    Instant availableUntil) {}
