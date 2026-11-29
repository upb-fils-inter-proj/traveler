package ro.upb.traveler.tourist.sms;

import java.time.Duration;
import java.util.Optional;

/** Where the log provider keeps the hash of the active code of a phone number. */
interface OtpStore {

  /** The salted hash of a code and the number of wrong attempts so far. */
  record Otp(String salt, String hash, int attempts) {}

  /** Replaces the code of the phone number. It disappears after the time to live. */
  void save(String phoneE164, Otp otp, Duration ttl);

  Optional<Otp> find(String phoneE164);

  /** Counts a wrong attempt and returns the new total. */
  int incrementAttempts(String phoneE164);

  /** Removes the code. True only for the caller that actually removed it. */
  boolean delete(String phoneE164);
}
