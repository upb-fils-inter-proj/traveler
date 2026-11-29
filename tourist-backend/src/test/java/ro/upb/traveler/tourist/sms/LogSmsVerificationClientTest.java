package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class LogSmsVerificationClientTest {

  private static final String PHONE = "+40721234678";
  private static final Pattern LOGGED_CODE = Pattern.compile("SMS code for (\\S+): (\\d+) ");

  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-11-29T10:00:00Z"));
  private final InMemoryOtpStore store = new InMemoryOtpStore(now::get);
  private final LogSmsVerificationClient client =
      new LogSmsVerificationClient(store, new SecureRandom());
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private Logger logger;

  @BeforeEach
  void captureLog() {
    logger = (Logger) LoggerFactory.getLogger(LogSmsVerificationClient.class);
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void releaseLog() {
    logger.detachAppender(logs);
  }

  private String sendAndReadCode() {
    logs.list.clear();
    client.sendCode(PHONE);
    Matcher m = LOGGED_CODE.matcher(logs.list.get(logs.list.size() - 1).getFormattedMessage());
    assertThat(m.find()).isTrue();
    return m.group(2);
  }

  private static String wrong(String code) {
    return code.equals("000000") ? "000001" : "000000";
  }

  @Test
  void theCodeHasSixDigits() {
    for (int i = 0; i < 50; i++) {
      assertThat(sendAndReadCode()).matches("\\d{6}");
    }
  }

  @Test
  void logsOneWarnLineWithTheMaskedPhoneAndTheCode() {
    String code = sendAndReadCode();

    assertThat(logs.list).hasSize(1);
    ILoggingEvent event = logs.list.get(0);
    assertThat(event.getLevel()).isEqualTo(Level.WARN);
    assertThat(event.getFormattedMessage())
        .startsWith("SMS code for +4072****678: " + code)
        .contains("test-environment replacement for a real SMS")
        .doesNotContain(PHONE);
  }

  @Test
  void storesOnlyASaltedHashNeverTheCode() {
    String code = sendAndReadCode();

    OtpStore.Otp stored = store.peek(PHONE).orElseThrow();
    assertThat(stored.hash()).hasSize(64).doesNotContain(code).isNotEqualTo(code);
    assertThat(stored.salt()).isNotBlank();
    assertThat(stored.toString()).doesNotContain(code);
    assertThat(stored.attempts()).isZero();
  }

  @Test
  void theSameCodeGetsADifferentHashForEachSend() {
    // Different salts: the hash differs even if a code repeats.
    sendAndReadCode();
    String first = store.peek(PHONE).orElseThrow().salt();
    sendAndReadCode();
    assertThat(store.peek(PHONE).orElseThrow().salt()).isNotEqualTo(first);
  }

  @Test
  void theRightCodeIsValidOnce() {
    String code = sendAndReadCode();

    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.VALID);
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.EXPIRED);
  }

  @Test
  void whitespaceAroundTheCodeIsIgnored() {
    String code = sendAndReadCode();

    assertThat(client.checkCode(PHONE, " " + code + " ")).isEqualTo(VerificationResult.VALID);
  }

  @Test
  void aWrongCodeIsInvalidAndTheRightOneStillWorks() {
    String code = sendAndReadCode();

    assertThat(client.checkCode(PHONE, wrong(code))).isEqualTo(VerificationResult.INVALID);
    assertThat(client.checkCode(PHONE, null)).isEqualTo(VerificationResult.INVALID);
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.VALID);
  }

  @Test
  void theFifthWrongAttemptBurnsTheCode() {
    String code = sendAndReadCode();

    for (int i = 0; i < 4; i++) {
      assertThat(client.checkCode(PHONE, wrong(code))).isEqualTo(VerificationResult.INVALID);
    }
    assertThat(client.checkCode(PHONE, wrong(code)))
        .isEqualTo(VerificationResult.TOO_MANY_ATTEMPTS);

    // Even the right code no longer works.
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.EXPIRED);
    assertThat(store.peek(PHONE)).isEmpty();
  }

  @Test
  void fourWrongAttemptsStillAllowTheRightCode() {
    String code = sendAndReadCode();

    for (int i = 0; i < 4; i++) {
      client.checkCode(PHONE, wrong(code));
    }
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.VALID);
  }

  @Test
  void theCodeExpiresAfterTenMinutes() {
    String code = sendAndReadCode();

    now.set(now.get().plus(Duration.ofMinutes(10)).minusSeconds(1));
    assertThat(client.checkCode(PHONE, wrong(code))).isEqualTo(VerificationResult.INVALID);

    now.set(now.get().plusSeconds(2));
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.EXPIRED);
  }

  @Test
  void aNumberWithoutACodeIsExpired() {
    assertThat(client.checkCode("+40700000000", "123456")).isEqualTo(VerificationResult.EXPIRED);
  }

  @Test
  void aNewCodeReplacesTheOldOneAndResetsTheAttempts() {
    String first = sendAndReadCode();
    client.checkCode(PHONE, wrong(first));
    client.checkCode(PHONE, wrong(first));

    String second = sendAndReadCode();

    assertThat(store.peek(PHONE).orElseThrow().attempts()).isZero();
    if (!first.equals(second)) {
      assertThat(client.checkCode(PHONE, first)).isEqualTo(VerificationResult.INVALID);
    }
    assertThat(client.checkCode(PHONE, second)).isEqualTo(VerificationResult.VALID);
  }

  @Test
  void codesOfDifferentNumbersAreIndependent() {
    String code = sendAndReadCode();

    assertThat(client.checkCode("+40722222222", code)).isEqualTo(VerificationResult.EXPIRED);
    assertThat(client.checkCode(PHONE, code)).isEqualTo(VerificationResult.VALID);
  }
}
