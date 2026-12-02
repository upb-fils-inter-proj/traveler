package ro.upb.traveler.admin.testsupport;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ro.upb.traveler.admin.security.StaffRepository;
import ro.upb.traveler.admin.security.StaffUser;

/** One active staff member per role; any other subject has no staff row. */
public class InMemoryStaffRepository implements StaffRepository {

  public static final String ISSUER = "https://auth.test/application/o/traveler-admin/";

  /** The ids of the two stores the partner accounts belong to (see {@code addPartner}). */
  public static final UUID STORE_A = UUID.randomUUID();

  public static final UUID STORE_B = UUID.randomUUID();

  public static final StaffUser CITY_ADMIN =
      new StaffUser(UUID.randomUUID(), "city@example.ro", StaffUser.CITY_ADMIN);
  public static final StaffUser TRAVELER_ADMIN =
      new StaffUser(UUID.randomUUID(), "admin@example.ro", StaffUser.TRAVELER_ADMIN);

  /** A partner of store A: scans vouchers, sees the statistics. */
  public static final StaffUser PARTNER =
      new StaffUser(UUID.randomUUID(), "partner@example.ro", StaffUser.PARTNER, STORE_A);

  /** A partner admin of store A: also manages the rewards of the store. */
  public static final StaffUser PARTNER_ADMIN =
      new StaffUser(
          UUID.randomUUID(), "partner-admin@example.ro", StaffUser.PARTNER_ADMIN, STORE_A);

  /** A partner of store B, for the tests of the isolation between stores. */
  public static final StaffUser PARTNER_B =
      new StaffUser(UUID.randomUUID(), "partner-b@example.ro", StaffUser.PARTNER, STORE_B);

  /** A partner admin of store B. */
  public static final StaffUser PARTNER_ADMIN_B =
      new StaffUser(
          UUID.randomUUID(), "partner-admin-b@example.ro", StaffUser.PARTNER_ADMIN, STORE_B);

  private static final Map<String, StaffUser> BY_SUBJECT =
      Map.of(
          "city-admin-subject", CITY_ADMIN,
          "traveler-admin-subject", TRAVELER_ADMIN,
          "partner-subject", PARTNER,
          "partner-b-subject", PARTNER_B,
          "partner-admin-subject", PARTNER_ADMIN,
          "partner-admin-b-subject", PARTNER_ADMIN_B);

  @Override
  public Optional<StaffUser> findActive(String issuer, String subject) {
    return ISSUER.equals(issuer) ? Optional.ofNullable(BY_SUBJECT.get(subject)) : Optional.empty();
  }
}
