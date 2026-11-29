package ro.upb.traveler.admin.tourist;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A tourist account as the Accounts section shows it: the minimum to find an account and manage its
 * status. The names and the phone are null until the tourist completed the profile.
 */
public record TouristResponse(
    UUID id,
    String firstName,
    String lastName,
    String phoneMasked,
    String status,
    Instant createdAt,
    Instant lastLoginAt) {

  public record Page(List<TouristResponse> items, int page, int size, long total) {}
}
