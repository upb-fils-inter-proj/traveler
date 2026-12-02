package ro.upb.traveler.tourist.sms;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * {@code traveler.sms.provider} (env {@code TRAVELER_SMS_PROVIDER}): which provider sends codes,
 * {@code log} or {@code twilio}. {@code traveler.sms.twilio.*} holds the Twilio Verify settings,
 * only used by the {@code twilio} provider.
 */
@ConfigurationProperties(prefix = "traveler.sms")
public record SmsProperties(String provider, Twilio twilio) {

  @ConstructorBinding
  public SmsProperties {}

  /** For tests and code: no Twilio settings. */
  public SmsProperties(String provider) {
    this(provider, null);
  }

  /**
   * @param accountSid {@code TRAVELER_TWILIO_ACCOUNT_SID}, starts with AC
   * @param apiKeySid {@code TRAVELER_TWILIO_API_KEY_SID}, starts with SK, the Basic auth user
   * @param apiKeySecret {@code TRAVELER_TWILIO_API_KEY_SECRET}, the Basic auth password
   * @param verifyServiceSid {@code TRAVELER_TWILIO_VERIFY_SERVICE_SID}, starts with VA
   * @param baseUrl the Verify API, only changed in tests
   */
  public record Twilio(
      String accountSid,
      String apiKeySid,
      String apiKeySecret,
      String verifyServiceSid,
      String baseUrl) {

    @Override
    public String toString() {
      return "Twilio[accountSid=" + accountSid + ", secret hidden]";
    }
  }
}
