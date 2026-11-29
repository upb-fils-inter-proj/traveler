package ro.upb.traveler.tourist.sms;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** OtpStore for unit tests, with a clock the test can move to let a code expire. */
class InMemoryOtpStore implements OtpStore {

  private final Supplier<Instant> now;
  private final Map<String, Otp> codes = new HashMap<>();
  private final Map<String, Instant> expiry = new HashMap<>();

  InMemoryOtpStore(Supplier<Instant> now) {
    this.now = now;
  }

  @Override
  public void save(String phoneE164, Otp otp, Duration ttl) {
    codes.put(phoneE164, otp);
    expiry.put(phoneE164, now.get().plus(ttl));
  }

  @Override
  public Optional<Otp> find(String phoneE164) {
    Instant until = expiry.get(phoneE164);
    if (until != null && !now.get().isBefore(until)) {
      codes.remove(phoneE164);
      expiry.remove(phoneE164);
    }
    return Optional.ofNullable(codes.get(phoneE164));
  }

  @Override
  public int incrementAttempts(String phoneE164) {
    Otp otp = codes.get(phoneE164);
    Otp next = new Otp(otp.salt(), otp.hash(), otp.attempts() + 1);
    codes.put(phoneE164, next);
    return next.attempts();
  }

  @Override
  public boolean delete(String phoneE164) {
    expiry.remove(phoneE164);
    return codes.remove(phoneE164) != null;
  }

  Optional<Otp> peek(String phoneE164) {
    return Optional.ofNullable(codes.get(phoneE164));
  }
}
