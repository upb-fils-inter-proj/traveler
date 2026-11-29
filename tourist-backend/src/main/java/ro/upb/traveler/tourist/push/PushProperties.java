package ro.upb.traveler.tourist.push;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code traveler.push.*}.
 *
 * @param provider {@code log} (test environment) or {@code fcm}; anything else stops the startup
 * @param fcm settings of the {@code fcm} provider, unused with {@code log}
 */
@ConfigurationProperties(prefix = "traveler.push")
public record PushProperties(String provider, Fcm fcm) {

  /**
   * @param serviceAccountJson the content of the service account key file of the Firebase project
   *     (env {@code TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON}); never logged
   * @param baseUrl the FCM API, only changed by tests
   */
  public record Fcm(String serviceAccountJson, String baseUrl) {}
}
