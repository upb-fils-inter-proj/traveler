package ro.upb.traveler.tourist.sms;

import java.security.SecureRandom;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Chooses the {@link SmsVerificationClient} from {@code traveler.sms.provider}. The only value is
 * {@code log}, for the test environment. A missing or unknown value stops the application at
 * startup, so a deployment never runs without knowing how codes are sent.
 *
 * <p>To add a real provider (e.g. Twilio Verify): implement {@link SmsVerificationClient}, add its
 * name to the switch below and read its settings from {@code traveler.sms.*}.
 */
@Configuration
@EnableConfigurationProperties(SmsProperties.class)
class SmsConfig {

  @Bean
  SmsVerificationClient smsVerificationClient(SmsProperties properties, StringRedisTemplate redis) {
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
