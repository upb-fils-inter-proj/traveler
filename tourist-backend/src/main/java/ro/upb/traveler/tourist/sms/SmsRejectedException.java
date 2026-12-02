package ro.upb.traveler.tourist.sms;

/**
 * The SMS provider is working but refused the request because of its content. It is not a failure
 * of the provider: it does not count for the circuit breaker and is not an {@link
 * SmsUnavailableException}. The profile endpoints turn the subclasses into their usual 400 and 429
 * answers.
 */
public abstract class SmsRejectedException extends RuntimeException {

  protected SmsRejectedException(String message) {
    super(message);
  }

  /** The provider does not accept the phone number (or it cannot receive SMS, e.g. a landline). */
  public static class InvalidPhone extends SmsRejectedException {
    public InvalidPhone(String message) {
      super(message);
    }
  }

  /** The provider's own limit for codes to one number is reached. */
  public static class TooManyRequests extends SmsRejectedException {
    public TooManyRequests(String message) {
      super(message);
    }
  }
}
