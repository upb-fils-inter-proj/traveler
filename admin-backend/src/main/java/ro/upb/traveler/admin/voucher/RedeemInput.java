package ro.upb.traveler.admin.voucher;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of POST /admin/my-store/vouchers/redeem: the token scanned from the QR code. There is no
 * store in the body: the store is the one of the signed-in partner.
 */
public record RedeemInput(@NotBlank @Size(max = 512) String qrToken) {

  /** Never print the token, not even in a log line that shows the input by mistake. */
  @Override
  public String toString() {
    return "RedeemInput[qrToken=***]";
  }
}
