package ro.upb.traveler.tourist.sms;

/**
 * The SMS provider could not be used: the call failed, took too long, or its circuit breaker is
 * open. The caller answers 503 for the profile feature.
 */
public class SmsUnavailableException extends RuntimeException {

  public SmsUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
