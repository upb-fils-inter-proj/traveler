package ro.upb.traveler.admin.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import ro.upb.traveler.admin.attraction.AttractionInput;

/**
 * Body of POST /admin/partners: the store and its first partner admin ({@code newAccount}). More
 * accounts are added on the staff accounts page.
 */
public record PartnerOnboardingInput(
    @NotBlank @Size(max = 120) String storeName,
    @NotBlank @Size(max = 300) String address,
    @NotNull @Valid AttractionInput.Location location,
    @Size(max = 254) @Pattern(regexp = EMAIL, message = "must be a valid email address")
        String contactEmail,
    @NotNull @Valid NewAccount newAccount) {

  static final String EMAIL = "[^@\\s]+@[^@\\s]+\\.[^@\\s]+";

  public record NewAccount(
      @NotBlank @Size(max = 254) @Pattern(regexp = EMAIL, message = "must be a valid email address")
          String email,
      @NotBlank @Size(max = 120) String name) {}
}
