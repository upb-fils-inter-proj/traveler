package ro.upb.traveler.tourist.profile;

import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.ratelimit.RedisRateLimiter;
import ro.upb.traveler.tourist.ratelimit.RedisRateLimiter.Decision;
import ro.upb.traveler.tourist.sms.PhoneNumbers;
import ro.upb.traveler.tourist.sms.SmsVerificationClient;

/** Sends verification codes, within the rate limits. */
@Service
class PhoneVerificationService {

  /** Codes per phone number and hour. */
  static final int PHONE_LIMIT = 5;

  /** Codes per account and hour, so one account cannot try many numbers. */
  static final int USER_LIMIT = 10;

  static final Duration WINDOW = Duration.ofHours(1);

  private final ProfileRepository profiles;
  private final SmsVerificationClient sms;
  private final RedisRateLimiter limiter;

  PhoneVerificationService(
      ProfileRepository profiles, SmsVerificationClient sms, RedisRateLimiter limiter) {
    this.profiles = profiles;
    this.sms = sms;
    this.limiter = limiter;
  }

  /**
   * Sends a code to the phone number.
   *
   * <p>Every request counts for the account, also the refused ones, so an account cannot find out
   * which numbers are taken faster than the limit. Only a code that is really sent counts for the
   * phone number.
   *
   * @throws ApiException 400 for an invalid number, 409 if another account has it, 429 above the
   *     limits
   */
  void sendCode(UUID userId, String rawPhone) {
    String phone = PhoneNumbers.normalize(rawPhone).orElseThrow(ApiException::invalidPhone);
    check(limiter.tryAcquire("rl:otp-user:" + userId, USER_LIMIT, WINDOW));
    if (profiles.findUserIdByPhone(phone).filter(owner -> !owner.equals(userId)).isPresent()) {
      throw ApiException.phoneTaken();
    }
    check(limiter.tryAcquire("rl:otp-phone:" + phone, PHONE_LIMIT, WINDOW));
    sms.sendCode(phone);
  }

  private static void check(Decision decision) {
    if (!decision.allowed()) {
      throw ApiException.rateLimited(decision.retryAfterSeconds());
    }
  }
}
