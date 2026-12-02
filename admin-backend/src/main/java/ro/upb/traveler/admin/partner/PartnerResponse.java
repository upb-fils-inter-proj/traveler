package ro.upb.traveler.admin.partner;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ro.upb.traveler.admin.attraction.GeoPoint;
import ro.upb.traveler.admin.staff.StaffAccount;

/** A partner store as the admin web app sees it, with its staff accounts. */
public record PartnerResponse(
    UUID id,
    String storeName,
    String address,
    GeoPoint location,
    String contactEmail,
    String status,
    List<StaffMember> staff,
    Instant createdAt) {

  /** A staff account of the store (partner or partner admin). */
  public record StaffMember(UUID id, String email, String role, String status) {

    static StaffMember of(StaffAccount a) {
      return new StaffMember(a.id(), a.email(), a.role(), a.status());
    }
  }

  static PartnerResponse of(Partner p, List<StaffAccount> accounts) {
    return new PartnerResponse(
        p.id(),
        p.storeName(),
        p.address(),
        p.location(),
        p.contactEmail(),
        p.status(),
        accounts.stream().map(StaffMember::of).toList(),
        p.createdAt());
  }

  public record Page(List<PartnerResponse> items) {}

  /** The setup link is shown once, and never stored: it is the link of the first partner admin. */
  public record Onboarded(PartnerResponse partner, String setupLink) {}
}
