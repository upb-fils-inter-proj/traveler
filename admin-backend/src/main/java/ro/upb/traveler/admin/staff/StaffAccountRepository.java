package ro.upb.traveler.admin.staff;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Staff accounts for management (the sign-in lookup is {@code StaffRepository}). */
public interface StaffAccountRepository {

  /** Sorted by email. */
  List<StaffAccount> findAll(boolean includeDeactivated);

  Optional<StaffAccount> findById(UUID id);

  boolean existsByEmail(String email);

  /** The accounts of one store, sorted by email. */
  List<StaffAccount> findByPartner(UUID partnerId);

  /**
   * Inserts an active account; {@code partnerId} is the store of a partner role, else null.
   *
   * @throws org.springframework.dao.DuplicateKeyException when the email or identity exists
   */
  StaffAccount insert(String issuer, String subject, String email, String role, UUID partnerId);

  /** Sets the role and the store together (null for a role without a store). */
  void updateRole(UUID id, String role, UUID partnerId);

  void updateStatus(UUID id, String status);
}
