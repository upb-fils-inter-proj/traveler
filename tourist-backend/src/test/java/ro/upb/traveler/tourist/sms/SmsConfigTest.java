package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

class SmsConfigTest {

  private final SmsConfig config = new SmsConfig();
  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

  @Test
  void theLogProviderIsSelectedByName() {
    assertThat(config.smsVerificationClient(new SmsProperties("log"), redis))
        .isInstanceOf(LogSmsVerificationClient.class);
    assertThat(config.smsVerificationClient(new SmsProperties(" LOG "), redis))
        .isInstanceOf(LogSmsVerificationClient.class);
  }

  @Test
  void anUnknownProviderStopsTheStartup() {
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties("twilio"), redis))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("traveler.sms.provider")
        .hasMessageContaining("twilio")
        .hasMessageContaining("production needs a real provider");
  }

  @Test
  void aMissingProviderStopsTheStartup() {
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(null), redis))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(""), redis))
        .isInstanceOf(IllegalStateException.class);
  }
}
