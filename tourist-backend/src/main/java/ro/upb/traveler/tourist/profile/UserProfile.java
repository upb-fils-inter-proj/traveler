package ro.upb.traveler.tourist.profile;

import java.time.Instant;
import java.util.UUID;
import ro.upb.traveler.tourist.auth.AccountStatus;

/**
 * A row of user_profiles together with the status of its account (app_users.status). The phone
 * number is stored in E.164 form and is unique: one account per phone.
 */
record UserProfile(
    UUID userId,
    String firstName,
    String lastName,
    String phoneE164,
    Instant phoneVerifiedAt,
    Instant ageConfirmedAt,
    String language,
    int pointsBalance,
    AccountStatus status) {}
