package ro.upb.traveler.tourist.push;

/** A push that was not sent. The message never holds a device token. */
public class PushException extends Exception {

  private final boolean tokenInvalid;

  public PushException(String message) {
    this(message, false, null);
  }

  public PushException(String message, Throwable cause) {
    this(message, false, cause);
  }

  /**
   * @param tokenInvalid true when the provider says the token is not valid any more (the app was
   *     removed or the token rotated), so it can be deleted
   */
  public PushException(String message, boolean tokenInvalid, Throwable cause) {
    super(message, cause);
    this.tokenInvalid = tokenInvalid;
  }

  public boolean tokenInvalid() {
    return tokenInvalid;
  }
}
