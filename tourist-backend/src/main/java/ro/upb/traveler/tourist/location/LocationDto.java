package ro.upb.traveler.tourist.location;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Body of {@code POST /me/location}. {@code recordedAt} is the time of the fix on the device
 * (ISO-8601); it is optional and defaults to the server time.
 */
public record LocationDto(
    @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
    @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon,
    @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("10000") Float accuracyM,
    Instant recordedAt) {}
