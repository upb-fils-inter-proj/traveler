package ro.upb.traveler.tourist.push;

import java.util.Map;
import java.util.UUID;

/**
 * One notification for one device token.
 *
 * @param userId only for logs and statistics, never sent to the provider
 * @param platform {@code android} or {@code ios}
 * @param data key and value strings that the app reads (for a danger alert: {@code type} and {@code
 *     attractionId})
 */
public record PushMessage(
    UUID userId,
    String platform,
    String token,
    String title,
    String body,
    Map<String, String> data) {

  /** A token as it may be written to a log: the last four characters only. */
  public static String mask(String token) {
    if (token == null || token.length() < 12) {
      return "****";
    }
    return "****" + token.substring(token.length() - 4);
  }
}
