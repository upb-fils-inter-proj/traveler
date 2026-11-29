package ro.upb.traveler.admin.authentik;

/** authentik refused to create a user because of its own validation (for example, it exists). */
public class AuthentikConflictException extends AuthentikException {

  public AuthentikConflictException(String message) {
    super(message);
  }
}
