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
            () -> config.smsVerificationClient(new SmsProperties("twilio"), redis, breakers))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("traveler.sms.provider")
        .hasMessageContaining("twilio")
        .hasMessageContaining("production needs a real provider");
  }

  @Test
  void aMissingProviderStopsTheStartup() {
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(null), redis, breakers))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> config.smsVerificationClient(new SmsProperties(""), redis, breakers))
        .isInstanceOf(IllegalStateException.class);
  }
}
