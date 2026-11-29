package ro.upb.traveler.admin.reward;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body of the removal endpoints. The length of at least 10 characters is checked on the trimmed
 * text by the service.
 */
public record RemovalInput(@NotNull @Size(max = 1000) String reason) {}
