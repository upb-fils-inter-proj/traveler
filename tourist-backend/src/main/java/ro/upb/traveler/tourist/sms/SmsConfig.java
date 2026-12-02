package ro.upb.traveler.tourist.sms;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import ro.upb.traveler.tourist.resilience.Breakers;

/**
 * Chooses the {@link SmsVerificationClient} from {@code traveler.sms.provider}. The only value is
 * {@code log}, for the test environment. A missing or unknown value stops the application at
 * startup, so a deployment never runs without knowing how codes are sent.
 *
 * <p>Whatever the provider, it is wrapped in {@link ResilientSmsVerificationClient}: a timeout of
 * {@value #CALL_TIMEOUT_SECONDS} s per call and the {@code smsProvider} circuit breaker.
 *
 * <p>To add a real provider (e.g. Twilio Verify): implement {@link SmsVerificationClient}, add its
 * name to the switch below and read its settings from {@code traveler.sms.*}.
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
      default ->
          throw new IllegalStateException(
              "traveler.sms.provider must be one of [log], but is '"
                  + provider
                  + "'. Set TRAVELER_SMS_PROVIDER. The log provider only suits the test"
                  + " environment: production needs a real provider.");
    };
  }
}
