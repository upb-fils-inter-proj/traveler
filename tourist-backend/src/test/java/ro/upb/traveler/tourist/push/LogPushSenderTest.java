package ro.upb.traveler.tourist.push;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LogPushSenderTest {

  private static final String TOKEN = "fcm-token-0123456789abcdefWXYZ";

  private final Logger logger = (Logger) LoggerFactory.getLogger(LogPushSender.class);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  @BeforeEach
  void attach() {
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.INFO);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(appender);
  }

  @Test
  void writesOneInfoLineWithTheUserIdAndTheMaskedToken() {
    UUID user = UUID.randomUUID();

    new LogPushSender()
        .send(
            new PushMessage(
                user,
                "android",
                TOKEN,
                "Atenție: Peleș",
                "Drum închis",
                Map.of("type", "danger", "attractionId", UUID.randomUUID().toString())));

    assertThat(appender.list).hasSize(1);
    ILoggingEvent line = appender.list.get(0);
    assertThat(line.getLevel()).isEqualTo(Level.INFO);
    assertThat(line.getFormattedMessage())
        .contains(user.toString())
        .contains("****WXYZ")
        .doesNotContain(TOKEN)
        .doesNotContain("0123456789")
        .doesNotContain("Drum închis");
  }

  @Test
  void aShortTokenIsMaskedCompletely() {
    assertThat(PushMessage.mask("abc")).isEqualTo("****");
    assertThat(PushMessage.mask(null)).isEqualTo("****");
    assertThat(PushMessage.mask(TOKEN)).isEqualTo("****WXYZ");
  }
}
