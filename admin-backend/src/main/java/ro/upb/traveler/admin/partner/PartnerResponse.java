package ro.upb.traveler.admin.partner;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ro.upb.traveler.admin.attraction.GeoPoint;

/** A partner store as the admin web app sees it. */
public record PartnerResponse(
    UUID id,
    String storeName,
    String address,
    GeoPoint location,
    String contactEmail,
    String status,
    UUID staffUserId,
    String staffEmail,
    Instant createdAt) {

  static PartnerResponse of(Partner p, String staffEmail) {
    return new PartnerResponse(
        p.id(),
        p.storeName(),
        p.address(),
        p.location(),
        p.contactEmail(),
        p.status(),
        p.staffUserId(),
        staffEmail,
        p.createdAt());
  }

  public record Page(List<PartnerResponse> items) {}

  /** The setup link is shown once, and only when the account was created; it is never stored. */
  public record Onboarded(PartnerResponse partner, String setupLink) {}
}
