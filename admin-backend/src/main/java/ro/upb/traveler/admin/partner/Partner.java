package ro.upb.traveler.admin.partner;

import java.time.Instant;
import java.util.UUID;
import ro.upb.traveler.admin.attraction.GeoPoint;

/** A row of partners: a partner store and its location. Its accounts are in staff_users. */
public record Partner(
    UUID id,
    String storeName,
    String address,
    GeoPoint location,
    String contactEmail,
    String status,
    Instant createdAt) {

  public static final String ACTIVE = "active";
  public static final String DEACTIVATED = "deactivated";

  public boolean active() {
    return ACTIVE.equals(status);
  }
}
