package ro.upb.traveler.tourist.push;

import java.time.Clock;
import java.util.Locale;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the {@link PushSender} from {@code traveler.push.provider}: {@code log} (the default, for
 * the test environment) or {@code fcm}. A blank or unknown value, or {@code fcm} without a service
 * account, stops the application at startup, so a deployment never runs without knowing how pushes
 * are sent.
 */
@Configuration
@EnableConfigurationProperties(PushProperties.class)
class PushConfig {

  @Bean
  PushSender pushSender(PushProperties properties, Clock clock) {
    String provider = properties.provider() == null ? "" : properties.provider().strip();
    return switch (provider.toLowerCase(Locale.ROOT)) {
      case "log" -> new LogPushSender();
      case "fcm" -> fcm(properties, clock);
      default ->
          throw new IllegalStateException(
              "traveler.push.provider must be one of [log, fcm], but is '"
                  + provider
                  + "'. Set TRAVELER_PUSH_PROVIDER. The log provider only suits the test"
                  + " environment: it sends nothing.");
    };
  }

  private static PushSender fcm(PushProperties properties, Clock clock) {
    PushProperties.Fcm fcm = properties.fcm();
    if (fcm == null || fcm.serviceAccountJson() == null || fcm.serviceAccountJson().isBlank()) {
      throw new IllegalStateException(
          "traveler.push.provider is fcm, but no service account is set. Set"
              + " TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON to the content of the key file of the"
              + " Firebase project, or use the log provider.");
    }
    return FcmPushSender.create(fcm.serviceAccountJson(), fcm.baseUrl(), clock);
  }
}
