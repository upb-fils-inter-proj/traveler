package ro.upb.traveler.tourist.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Provider of the test environment: nothing is sent, one INFO line is written with the user id and
 * the masked token (last four characters). The title and the body are not logged.
 */
public class LogPushSender implements PushSender {

  private static final Logger log = LoggerFactory.getLogger(LogPushSender.class);

  @Override
  public void send(PushMessage message) {
    log.info(
        "Push for user {} on {} (token {}), type {} (log provider, nothing is sent)",
        message.userId(),
        message.platform(),
        PushMessage.mask(message.token()),
        message.data().getOrDefault("type", "-"));
  }
}
