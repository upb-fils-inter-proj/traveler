package ro.upb.traveler.tourist.rewards;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.Feature;
import ro.upb.traveler.tourist.features.RequiresFeature;

/** Redeeming points for a voucher and the voucher list. */
@RestController
class VoucherController {

  static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  private final RedemptionService redemptions;
  private final VoucherService vouchers;

  VoucherController(RedemptionService redemptions, VoucherService vouchers) {
    this.redemptions = redemptions;
    this.vouchers = vouchers;
  }

  /**
   * 201 with the voucher and the new balance. With an {@code Idempotency-Key} a retry answers 201
   * again with the same voucher ({@code Idempotent-Replayed: true}) and deducts nothing.
   */
  @PostMapping("/vouchers")
  @RequiresFeature(Feature.MARKETPLACE)
  ResponseEntity<VoucherDto> redeem(
      CurrentUser user,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody RedeemRequest request) {
    Redemption redemption = redemptions.redeem(user.id(), request, idempotencyKey);
    ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
    if (redemption.replayed()) {
      response.header("Idempotent-Replayed", "true");
    }
    return response.body(vouchers.toDto(redemption));
  }

  /** The tourist's vouchers, newest first. */
  @GetMapping("/me/vouchers")
  @RequiresFeature(Feature.VOUCHERS)
  List<VoucherDto> mine(CurrentUser user) {
    return vouchers.list(user.id());
  }
}
