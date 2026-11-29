package ro.upb.traveler.tourist.sms;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ro.upb.traveler.tourist.sms.OtpStore.Otp;

/**
 * Provider for the test environment: no SMS is sent, the code is written to the log. Do not use it
 * in production, anyone who can read the log can verify any number.
 *
 * <p>The code has 6 digits from a {@link SecureRandom}. Only a SHA-256 hash with a random salt per
 * code is stored, for 10 minutes. After 5 wrong attempts the code is burned. A valid code works
 * once.
 */
public class LogSmsVerificationClient implements SmsVerificationClient {

  static final int CODE_LENGTH = 6;
  static final Duration TTL = Duration.ofMinutes(10);
  static final int MAX_ATTEMPTS = 5;

  private static final Logger log = LoggerFactory.getLogger(LogSmsVerificationClient.class);

  private final OtpStore store;
  private final SecureRandom random;

  LogSmsVerificationClient(OtpStore store, SecureRandom random) {
    this.store = store;
    this.random = random;
  }

  @Override
  public void sendCode(String phoneE164) {
    int bound = (int) Math.pow(10, CODE_LENGTH);
    String code = String.format("%0" + CODE_LENGTH + "d", random.nextInt(bound));
    byte[] salt = new byte[16];
    random.nextBytes(salt);
    String encodedSalt = Base64.getEncoder().encodeToString(salt);
    store.save(phoneE164, new Otp(encodedSalt, hash(encodedSalt, code), 0), TTL);
    log.warn(
        "SMS code for {}: {} (log provider, test-environment replacement for a real SMS,"
            + " nothing was sent)",
        PhoneNumbers.mask(phoneE164),
        code);
  }

  @Override
  public VerificationResult checkCode(String phoneE164, String code) {
    Optional<Otp> found = store.find(phoneE164);
    if (found.isEmpty()) {
      return VerificationResult.EXPIRED;
    }
    Otp otp = found.get();
    if (otp.attempts() >= MAX_ATTEMPTS) {
      store.delete(phoneE164);
      return VerificationResult.TOO_MANY_ATTEMPTS;
    }
    String candidate = hash(otp.salt(), code == null ? "" : code.strip());
    if (MessageDigest.isEqual(
        candidate.getBytes(StandardCharsets.UTF_8), otp.hash().getBytes(StandardCharsets.UTF_8))) {
      // Only one of two concurrent requests with the right code can remove it.
      return store.delete(phoneE164) ? VerificationResult.VALID : VerificationResult.EXPIRED;
    }
    if (store.incrementAttempts(phoneE164) >= MAX_ATTEMPTS) {
      store.delete(phoneE164);
      return VerificationResult.TOO_MANY_ATTEMPTS;
    }
    return VerificationResult.INVALID;
  }

  private static String hash(String salt, String code) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(salt.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest.digest(code.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
