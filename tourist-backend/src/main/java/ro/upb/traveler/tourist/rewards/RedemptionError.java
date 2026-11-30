package ro.upb.traveler.tourist.rewards;

import org.springframework.http.HttpStatus;

/** Why a redemption was refused; the name is the {@code code} of the error answer. */
enum RedemptionError {
  NOT_ENOUGH_POINTS(HttpStatus.CONFLICT, "You do not have enough points for this reward."),
  REWARD_UNAVAILABLE(HttpStatus.CONFLICT, "This reward is not available at this store."),
  PARTNER_REQUIRED(
      HttpStatus.BAD_REQUEST, "This reward is offered at several stores: send the partnerId."),
  IDEMPOTENCY_KEY_REUSED(
      HttpStatus.CONFLICT, "This Idempotency-Key was already used for another redemption."),
  PROFILE_INCOMPLETE(HttpStatus.FORBIDDEN, "Finish your profile before redeeming rewards."),
  VOUCHERS_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "Voucher redemption is not configured.");

  final HttpStatus status;
  final String detail;

  RedemptionError(HttpStatus status, String detail) {
    this.status = status;
    this.detail = detail;
  }
}
