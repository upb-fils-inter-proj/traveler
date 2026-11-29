package ro.upb.traveler.tourist.profile;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of POST /me/phone/send-code.
 *
 * @param phone E.164 ({@code +40721234567}); {@code 0721 234 567} is also accepted
 */
public record SendCodeRequest(@NotBlank(message = "REQUIRED") String phone) {}
