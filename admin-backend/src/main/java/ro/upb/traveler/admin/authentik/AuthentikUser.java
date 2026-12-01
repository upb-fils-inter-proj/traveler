package ro.upb.traveler.admin.authentik;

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
}
