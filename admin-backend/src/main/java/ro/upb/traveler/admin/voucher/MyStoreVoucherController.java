package ro.upb.traveler.admin.voucher;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.features.Feature;
import ro.upb.traveler.admin.features.RequiresFeature;
import ro.upb.traveler.admin.security.StaffAuthentication;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * The scan of a partner, in the partner's own store: only role partner may use it, and it takes no
 * store id. The store is the one of the signed-in account.
 */
@RestController
@RequestMapping("/admin/my-store/vouchers")
@RequiresFeature(Feature.SCANNER)
class MyStoreVoucherController {

  static final int MAX_KEY_LENGTH = 100;

  private final VoucherRedemptionService redemptions;

  MyStoreVoucherController(VoucherRedemptionService redemptions) {
    this.redemptions = redemptions;
  }

  /**
   * Marks the voucher as used. {@code Idempotency-Key} is optional: a caller that sends the same
   * key again after a 502 gets the first answer when the voucher was in fact used.
   */
  @PostMapping("/redeem")
  RedeemResponse redeem(
      @Valid @RequestBody RedeemInput input,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      StaffAuthentication auth) {
    if (idempotencyKey != null
        && (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH)) {
      throw ApiErrors.invalid(
          "Idempotency-Key", "must have 1 to " + MAX_KEY_LENGTH + " characters");
    }
    return redemptions.redeem(input.qrToken(), idempotencyKey, auth.getStaff());
  }
}
