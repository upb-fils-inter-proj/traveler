package ro.upb.traveler.tourist.sms;

/**
 * Sends and checks one-time codes for phone verification. The provider both creates and checks the
 * code, as Twilio Verify does, so the application never sees a code. A real provider implements
 * this interface and is selected with {@code traveler.sms.provider} (see {@link SmsConfig}).
 */
public interface SmsVerificationClient {

  /**
   * Sends a new code to the phone number and invalidates any earlier one.
   *
   * @param phoneE164 the number in E.164 form, e.g. {@code +40721234567}
   */
  void sendCode(String phoneE164);

  /**
   * Checks a code. A valid code can be used once.
   *
   * @param phoneE164 the number in E.164 form
   * @param code the code typed by the user
   */
  VerificationResult checkCode(String phoneE164, String code);
}
