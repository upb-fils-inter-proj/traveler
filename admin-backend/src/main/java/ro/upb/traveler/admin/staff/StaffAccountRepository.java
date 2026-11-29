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

  /**
   * Inserts an active account.
   *
   * @throws org.springframework.dao.DuplicateKeyException when the email or identity exists
   */
  StaffAccount insert(String issuer, String subject, String email, String role);

  void updateRole(UUID id, String role);

  void updateStatus(UUID id, String status);
}
