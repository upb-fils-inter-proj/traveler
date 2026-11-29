package ro.upb.traveler.tourist.danger;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.attractions.DangerCatalog;
import ro.upb.traveler.tourist.push.DeviceTokenRepository;
import ro.upb.traveler.tourist.push.PushException;
import ro.upb.traveler.tourist.push.PushMessage;
import ro.upb.traveler.tourist.push.PushSender;

/**
 * Sends the warning to the devices of the tourists who got the points, after the transaction has
 * committed. Title "Atenție: name" or "Warning: name" by the language of the profile, body the
 * warning, data {@code type=danger} and {@code attractionId}. A failure is logged and never
 * propagates: the points are already awarded and the app also finds the alert by polling.
 */
@Component
class DangerNotifier {

  private static final Logger log = LoggerFactory.getLogger(DangerNotifier.class);

  private final JdbcClient jdbc;
  private final DeviceTokenRepository tokens;
  private final PushSender sender;

  DangerNotifier(JdbcClient jdbc, DeviceTokenRepository tokens, PushSender sender) {
    this.jdbc = jdbc;
    this.tokens = tokens;
    this.sender = sender;
  }

  void notifyAll(List<Award> awards, DangerCatalog.State state) {
    for (Award award : awards) {
      try {
        notifyUser(award.userId(), state);
      } catch (RuntimeException e) {
        log.warn("Could not notify user {} of the danger alert: {}", award.userId(), e.toString());
      }
    }
  }

  private void notifyUser(UUID userId, DangerCatalog.State state) {
    String language =
        jdbc.sql("select language from user_profiles where user_id = :user")
            .param("user", userId)
            .query(String.class)
            .optional()
            .orElse("ro");
    boolean english = "en".equals(language);
    String title =
        (english ? "Warning: " : "Atenție: ") + (english ? state.nameEn() : state.nameRo());
    for (DeviceTokenRepository.Device device : tokens.devices(userId)) {
      PushMessage message =
          new PushMessage(
              userId,
              device.platform(),
              device.token(),
              title,
              state.message(),
              Map.of("type", "danger", "attractionId", state.attractionId().toString()));
      try {
        sender.send(message);
      } catch (PushException e) {
        log.warn(
            "Push for user {} (token {}) failed: {}",
            userId,
            PushMessage.mask(device.token()),
            e.getMessage());
        if (e.tokenInvalid()) {
          tokens.deleteInvalid(device.token());
        }
      } catch (RuntimeException e) {
        log.warn(
            "Push for user {} (token {}) failed: {}",
            userId,
            PushMessage.mask(device.token()),
            e.getClass().getSimpleName());
      }
    }
  }
}
