package ro.upb.traveler.admin.authentik;

/**
 * A user of authentik. {@code pk} addresses the user in the API, {@code uuid} is the token sub.
 * {@code superuser} and {@code type} come from authentik and decide whether staff management may
 * touch the user at all.
 */
public record AuthentikUser(
    int pk,
    String uuid,
    String username,
    String name,
    String email,
    boolean active,
    boolean superuser,
    String type) {

  /** A superuser (such as akadmin) or a service account: never changed by staff management. */
  public boolean isProtected() {
    return superuser || "service_account".equals(type) || "internal_service_account".equals(type);
  }
}
