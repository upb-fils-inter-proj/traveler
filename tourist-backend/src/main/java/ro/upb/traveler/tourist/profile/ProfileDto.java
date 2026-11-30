package ro.upb.traveler.tourist.profile;

import java.util.UUID;
import ro.upb.traveler.tourist.auth.AccountStatus;

/** The profile as the app sees it. */
public record ProfileDto(
    UUID userId,
    String firstName,
    String lastName,
    String phone,
    String language,
    int pointsBalance,
    AccountStatus status) {

  static ProfileDto of(UserProfile profile) {
    return new ProfileDto(
        profile.userId(),
        profile.firstName(),
        profile.lastName(),
        profile.phoneE164(),
        profile.language(),
        profile.pointsBalance(),
        profile.status());
  }
}
