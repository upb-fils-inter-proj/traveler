package ro.upb.traveler.tourist.sms;

/** Outcome of {@link SmsVerificationClient#checkCode}. */
public enum VerificationResult {
  /** The code is right. It cannot be used again. */
  VALID,
  /** The code is wrong. The user may try again. */
  INVALID,
  /** There is no active code: it timed out, was used, or was never sent. */
  EXPIRED,
  /** Too many wrong attempts. The code is burned, the user must ask for a new one. */
  TOO_MANY_ATTEMPTS
}
