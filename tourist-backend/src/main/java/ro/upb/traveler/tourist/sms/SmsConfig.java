package ro.upb.traveler.tourist.sms;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.resilience.Breakers;

/**
 * Chooses the {@link SmsVerificationClient} from {@code traveler.sms.provider}: {@code log} (test
 * environment) or {@code twilio} (Twilio Verify). A missing or unknown value, or a Twilio setting
 * that is missing or has the wrong prefix, stops the application at startup, so a deployment never
 * runs without knowing how codes are sent.
 *
 * <p>Whatever the provider, it is wrapped in {@link ResilientSmsVerificationClient}: a timeout of
 * {@value #CALL_TIMEOUT_SECONDS} s per call and the {@code smsProvider} circuit breaker.
 *
 * <p>To add another provider: implement {@link SmsVerificationClient}, add its name to the switch
 * below and read its settings from {@code traveler.sms.*}.
 */
@Configuration
@EnableConfigurationProperties(SmsProperties.class)
class SmsConfig {

  /** Per call; the breaker's slow call threshold (3 s) is the same. */
  static final int CALL_TIMEOUT_SECONDS = 3;

  @Bean
  SmsVerificationClient smsVerificationClient(
      SmsProperties properties, StringRedisTemplate redis, CircuitBreakerRegistry breakers) {
    return new ResilientSmsVerificationClient(
        provider(properties, redis),
        breakers.circuitBreaker(Breakers.SMS_PROVIDER),
        Duration.ofSeconds(CALL_TIMEOUT_SECONDS));
  }

  private static SmsVerificationClient provider(
      SmsProperties properties, StringRedisTemplate redis) {
    String provider = properties.provider() == null ? "" : properties.provider().strip();
    return switch (provider.toLowerCase(Locale.ROOT)) {
      case "log" -> new LogSmsVerificationClient(new RedisOtpStore(redis), new SecureRandom());
      case "twilio" ->
          twilio(
              properties.twilio(),
              RestClient.builder()
                  .requestFactory(
                      ClientHttpRequestFactoryBuilder.detect()
                          .build(
                              ClientHttpRequestFactorySettings.defaults()
                                  .withConnectTimeout(Duration.ofSeconds(1))
                                  .withReadTimeout(Duration.ofSeconds(2)))));
      default ->
          throw new IllegalStateException(
              "traveler.sms.provider must be one of [log, twilio], but is '"
                  + provider
                  + "'. Set TRAVELER_SMS_PROVIDER. The log provider only suits the test"
                  + " environment: production needs a real provider.");
    };
  }

  /**
   * Twilio calls: the builder carries the request factory (the caller sets connect 1 s and read 2
   * s, both under the 3 s timeout of the wrapper; tests give a mock server).
   */
  static SmsVerificationClient twilio(SmsProperties.Twilio settings, RestClient.Builder builder) {
    SmsProperties.Twilio twilio =
        settings == null ? new SmsProperties.Twilio(null, null, null, null, null) : settings;
    requireSid(twilio.accountSid(), "AC", "TRAVELER_TWILIO_ACCOUNT_SID");
    requireSid(twilio.apiKeySid(), "SK", "TRAVELER_TWILIO_API_KEY_SID");
    if (twilio.apiKeySecret() == null || twilio.apiKeySecret().isBlank()) {
      throw new IllegalStateException(
          "traveler.sms.provider is twilio, but TRAVELER_TWILIO_API_KEY_SECRET is not set.");
    }
    requireSid(twilio.verifyServiceSid(), "VA", "TRAVELER_TWILIO_VERIFY_SERVICE_SID");
    String baseUrl =
        twilio.baseUrl() == null || twilio.baseUrl().isBlank()
            ? "https://verify.twilio.com"
            : twilio.baseUrl().strip();
    RestClient http =
        builder
            .baseUrl(baseUrl)
            .defaultHeaders(headers ->
                headers.setBasicAuth(twilio.apiKeySid().strip(), twilio.apiKeySecret().strip()))
            .build();
    return new TwilioVerifyClient(http, twilio.verifyServiceSid().strip());
  }

  private static void requireSid(String value, String prefix, String variable) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(
          "traveler.sms.provider is twilio, but " + variable + " is not set.");
    }
    if (!value.strip().startsWith(prefix)) {
      throw new IllegalStateException(
          variable + " must start with " + prefix + " (check the value in the Twilio console).");
    }
  }
}
