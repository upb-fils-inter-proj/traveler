package ro.upb.traveler.admin.authentik;

import java.util.Collection;

/**
 * A user of authentik. {@code pk} addresses the user in the API, {@code uuid} is the token sub.
 * {@code superuser} and {@code type} come from authentik and decide whether staff management may
 * touch the user at all. {@code path} is the folder of the user in authentik; only users in {@link
 * #STAFF_PATH} are Traveler staff.
 */
public record AuthentikUser(
    int pk,
    String uuid,
    String username,
    String name,
    String email,
    boolean active,
    boolean superuser,
    String type,
    String path) {

  /** The authentik path of every Traveler staff user (the admin backend creates them there). */
  public static final String STAFF_PATH = "users/traveler-staff";

  /** A superuser (such as akadmin) or a service account: never changed by staff management. */
  public boolean isProtected() {
    return superuser || "service_account".equals(type) || "internal_service_account".equals(type);
  }

  /**
   * The one rule behind every staff flow: only a user in exactly {@link #STAFF_PATH} that is
   * neither a superuser nor a service account may be changed. The authentik service account of the
   * admin backend can touch any user, so this is the only barrier.
   *
   * @throws NotStaffAccountException (409) for any other user
   */
  public AuthentikUser requireTravelerStaff() {
    if (isProtected()) {
      throw NotStaffAccountException.protectedAccount();
    }
    if (!STAFF_PATH.equals(path)) {
      throw NotStaffAccountException.notStaff();
    }
    return this;
  }

  /**
   * The rule behind the deletion of a tourist's identity. Tourists have no path of their own in
   * authentik (they are enrolled in the default folder, or created by a source), so a tourist is
   * recognised by what it is not: not a superuser or service account, not in {@link #STAFF_PATH},
   * and not a member of a Traveler staff group. The service account of the admin backend can delete
   * any user, so this is the only barrier.
   *
   * @param groupNames the names of every group the user is a member of
   * @param staffGroupNames the names of the Traveler staff groups
   * @throws NotATouristException (409) for a protected account or for staff
   */
  public AuthentikUser requireTourist(
      Collection<String> groupNames, Collection<String> staffGroupNames) {
    if (isProtected()) {
      throw NotATouristException.protectedAccount();
    }
    if (STAFF_PATH.equals(path) || groupNames.stream().anyMatch(staffGroupNames::contains)) {
      throw NotATouristException.staff();
    }
    return this;
  }
}
