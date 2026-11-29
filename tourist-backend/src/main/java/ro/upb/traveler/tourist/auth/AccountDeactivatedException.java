package ro.upb.traveler.tourist.auth;

/** The account exists but is deactivated. */
public class AccountDeactivatedException extends RuntimeException {

  public AccountDeactivatedException() {
    super("This account is deactivated.");
  }
}
