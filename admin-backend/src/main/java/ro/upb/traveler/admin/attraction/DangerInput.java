package ro.upb.traveler.admin.attraction;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of PUT /admin/attractions/{id}/danger. The message is required (1 to 500 characters) when
 * the flag is set and dropped when it is cleared. A radius left out keeps the current one.
 */
public record DangerInput(
    @NotNull Boolean dangerFlag,
    @Size(max = 500) String dangerMessage,
    @Min(10) @Max(2000) Integer dangerRadiusM) {}
