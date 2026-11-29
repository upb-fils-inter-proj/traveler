package ro.upb.traveler.admin.partner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ro.upb.traveler.admin.attraction.GeoPoint;

/** Partner stores. */
public interface PartnerRepository {

  /** Sorted by store name (the service sorts again with the Romanian collation). */
  List<Partner> findAll(boolean includeDeactivated);

  Optional<Partner> findById(UUID id);

  Optional<Partner> findByStaffUserId(UUID staffUserId);

  /**
   * Inserts an active store.
   *
   * @throws org.springframework.dao.DuplicateKeyException when the staff account has a store
   */
  Partner insert(
      UUID staffUserId,
      String storeName,
      String address,
      GeoPoint location,
      String contactEmail,
      UUID createdBy);

  void update(UUID id, String storeName, String address, GeoPoint location, String contactEmail);

  void updateStatus(UUID id, String status);
}
