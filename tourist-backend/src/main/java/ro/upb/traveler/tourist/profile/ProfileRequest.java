package ro.upb.traveler.tourist.profile;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of PUT /me/profile. The message of every constraint is the error code the app maps to its
 * own text. Names are trimmed before they are validated.
 *
 * @param code the code received by SMS for {@code phone}
 * @param ageConfirmed the user confirms being at least 16; false or missing is refused
 * @param language {@code ro} or {@code en}; when missing the language stays as it is, or is {@code
 *     ro} for a new profile
 */
public record ProfileRequest(
    @NotBlank(message = "REQUIRED") @Size(max = 80, message = "TOO_LONG") String firstName,
    @NotBlank(message = "REQUIRED") @Size(max = 80, message = "TOO_LONG") String lastName,
    @NotBlank(message = "REQUIRED") String phone,
    @NotBlank(message = "REQUIRED") @Size(max = 10, message = "CODE_INVALID") String code,
    @AssertTrue(message = ApiException.AGE_NOT_CONFIRMED) boolean ageConfirmed,
    @Pattern(regexp = "ro|en", message = "INVALID_LANGUAGE") String language) {

  public ProfileRequest {
    firstName = firstName == null ? null : firstName.strip();
    lastName = lastName == null ? null : lastName.strip();
  }
}
