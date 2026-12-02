package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import ro.upb.traveler.tourist.resilience.Breakers;

class SmsConfigTest {

  private final SmsConfig config = new SmsConfig();
  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.ofDefaults();

  @Test
  void theLogProviderIsSelectedByName() {
    assertThat(config.smsVerificationClient(new SmsProperties("log"), redis, breakers))
        .isInstanceOf(ResilientSmsVerificationClient.class);
    assertThat(config.smsVerificationClient(new SmsProperties(" LOG "), redis, breakers))
        .isInstanceOf(ResilientSmsVerificationClient.class);
  }

  @Test
  void theClientGoesThroughTheSmsBreaker() {
    // The breaker exists in the registry once the client is built.
    config.smsVerificationClient(new SmsProperties("log"), redis, breakers);

    assertThat(breakers.find(Breakers.SMS_PROVIDER)).isPresent();
  }

  @Test
  void anUnknownProviderStopsTheStartup() {
    assertThatThrownBy(
            () -> config.smsVerificationClient(new SmsProperties("sendgrid"), redis, breakers))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("traveler.sms.provider")
        .hasMessageContaining("sendgrid")
        .hasMessageContaining("production needs a real provider");
  }

  private static SmsProperties twilio(String account, String key, String secret, String service) {
    return new SmsProperties(
        "twilio", new SmsProperties.Twilio(account, key, secret, service, null));
  }

  @Test
  void theTwilioProviderIsBuiltFromFourSettings() {
    assertThat(config.smsVerificationClient(twilio("AC1", "SK1", "secret", "VA1"), redis, breakers))
        .isInstanceOf(ResilientSmsVerificationClient.class);
  }

  @Test
  void aMissingTwilioSettingStopsTheStartupAndNamesIt() {
    String[][] cases = {
      {"", "SK1", "s", "VA1", "TRAVELER_TWILIO_ACCOUNT_SID"},
      {"AC1", " ", "s", "VA1", "TRAVELER_TWILIO_API_KEY_SID"},
      {"AC1", "SK1", "", "VA1", "TRAVELER_TWILIO_API_KEY_SECRET"},
      {"AC1", "SK1", "s", null, "TRAVELER_TWILIO_VERIFY_SERVICE_SID"},
    };
    for (String[] c : cases) {
      assertThatThrownBy(
              () -> config.smsVerificationClient(twilio(c[0], c[1], c[2], c[3]), redis, breakers))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining(c[4]);
    }
    assertThatThrownBy(
            () -> config.smsVerificationClient(new SmsProperties("twilio"), redis, breakers))
        .hasMessageContaining("TRAVELER_TWILIO_ACCOUNT_SID");
  }

  @Test
  void aWrongSidPrefixStopsTheStartup() {
    String[][] cases = {
      {"SK1", "SK1", "s", "VA1", "TRAVELER_TWILIO_ACCOUNT_SID must start with AC"},
      {"AC1", "AC1", "s", "VA1", "TRAVELER_TWILIO_API_KEY_SID must start with SK"},
      {"AC1", "SK1", "s", "SK1", "TRAVELER_TWILIO_VERIFY_SERVICE_SID must start with VA"},
    };
    for (String[] c : cases) {
      assertThatThrownBy(
              () -> config.smsVerificationClient(twilio(c[0], c[1], c[2], c[3]), redis, breakers))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining(c[4])
          .hasMessageNotContaining("secret");
    }
  }

  @Test
  void aMissingProviderStopsTheStartup() {
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(null), redis, breakers))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(""), redis, breakers))
        .isInstanceOf(IllegalStateException.class);
  }
}
