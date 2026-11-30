package ro.upb.traveler.admin.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import ro.upb.traveler.admin.attraction.AttractionInput;

/**
 * Body of POST /admin/partners: the store and exactly one of {@code newAccount} (creates the
 * partner staff account) and {@code staffUserId} (an existing partner staff account).
 */
public record PartnerOnboardingInput(
    @NotBlank @Size(max = 120) String storeName,
    @NotBlank @Size(max = 300) String address,
    @NotNull @Valid AttractionInput.Location location,
    @Size(max = 254) @Pattern(regexp = EMAIL, message = "must be a valid email address")
        String contactEmail,
    @Valid NewAccount newAccount,
    UUID staffUserId) {

  static final String EMAIL = "[^@\\s]+@[^@\\s]+\\.[^@\\s]+";

  public record NewAccount(
      @NotBlank @Size(max = 254) @Pattern(regexp = EMAIL, message = "must be a valid email address")
          String email,
      @NotBlank @Size(max = 120) String name) {}
}
