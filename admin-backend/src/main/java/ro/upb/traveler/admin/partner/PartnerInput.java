package ro.upb.traveler.admin.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import ro.upb.traveler.admin.attraction.AttractionInput;

/** Body of PUT /admin/partners/{id}. The contact email is required here. */
record PartnerInput(
    @NotBlank @Size(max = 120) String storeName,
    @NotBlank @Size(max = 300) String address,
    @NotNull @Valid AttractionInput.Location location,
    @NotBlank
        @Size(max = 254)
        @Pattern(regexp = PartnerOnboardingInput.EMAIL, message = "must be a valid email address")
        String contactEmail) {}
