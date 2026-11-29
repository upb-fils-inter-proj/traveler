package ro.upb.traveler.admin.authentik;

/** The identity provider did not answer, or answered with an error. Never carries secrets. */
public class AuthentikException extends RuntimeException {

  public AuthentikException(String message) {
    super(message);
  }

  public AuthentikException(String message, Throwable cause) {
    super(message, cause);
  }
}
