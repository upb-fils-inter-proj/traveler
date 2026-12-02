package ro.upb.traveler.admin.testsupport;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.staff.StaffAccountRepository;

/** staff_users in memory. {@link #failWrites} makes every write fail, as a broken database. */
public class InMemoryStaffAccountRepository implements StaffAccountRepository {

  private final Map<UUID, StaffAccount> rows = new LinkedHashMap<>();
  private boolean failWrites;

  public void reset() {
    rows.clear();
    failWrites = false;
  }

  public void failWrites(boolean fail) {
    this.failWrites = fail;
  }

  public StaffAccount add(StaffAccount account) {
    rows.put(account.id(), account);
    return account;
  }

  public StaffAccount add(String issuer, String subject, String email, String role, String status) {
    return add(issuer, subject, email, role, status, null);
  }

  public StaffAccount add(
      String issuer, String subject, String email, String role, String status, UUID partnerId) {
    return add(
        new StaffAccount(
            UUID.randomUUID(),
            issuer,
            subject,
            email,
            role,
            status,
            partnerId,
            Instant.parse("2026-11-29T10:00:00Z"),
            null));
  }

  public int size() {
    return rows.size();
  }

  @Override
  public List<StaffAccount> findAll(boolean includeDeactivated) {
    return rows.values().stream()
        .filter(a -> includeDeactivated || a.active())
        .sorted(Comparator.comparing(StaffAccount::email))
        .toList();
  }

  @Override
  public Optional<StaffAccount> findById(UUID id) {
    return Optional.ofNullable(rows.get(id));
  }

  @Override
  public boolean existsByEmail(String email) {
    return rows.values().stream().anyMatch(a -> a.email().equalsIgnoreCase(email));
  }

  @Override
  public List<StaffAccount> findByPartner(UUID partnerId) {
    return rows.values().stream()
        .filter(a -> partnerId.equals(a.partnerId()))
        .sorted(Comparator.comparing(StaffAccount::email))
        .toList();
  }

  @Override
  public StaffAccount insert(
      String issuer, String subject, String email, String role, UUID partnerId) {
    failIfBroken();
    if (existsByEmail(email)) {
      throw new DuplicateKeyException("staff_users_email_key");
    }
    return add(issuer, subject, email, role, StaffAccount.ACTIVE, partnerId);
  }

  @Override
  public void updateRole(UUID id, String role, UUID partnerId) {
    failIfBroken();
    rows.computeIfPresent(id, (k, a) -> a.withRole(role, partnerId));
  }

  @Override
  public void updateStatus(UUID id, String status) {
    failIfBroken();
    rows.computeIfPresent(id, (k, a) -> a.withStatus(status));
  }

  private void failIfBroken() {
    if (failWrites) {
      throw new DataAccessResourceFailureException("database is down");
    }
  }
}
