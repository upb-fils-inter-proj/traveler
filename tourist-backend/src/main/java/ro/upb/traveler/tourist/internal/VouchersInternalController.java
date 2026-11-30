package ro.upb.traveler.tourist.internal;

import java.time.ZoneOffset;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internalapi.VouchersApi;
import ro.upb.traveler.tourist.internalapi.model.RedeemRequest;
import ro.upb.traveler.tourist.internalapi.model.RedeemResult;
import ro.upb.traveler.tourist.rewards.ScanResult;
import ro.upb.traveler.tourist.rewards.VoucherScanService;

/**
 * Operations of VouchersApi in api/tourist-internal-api.yaml (US-08: voucher redemption). The scan
 * of a partner marks the voucher as used in one transaction, see {@link VoucherScanService}; the
 * refusals are answered by {@link VouchersInternalExceptionHandler}.
 */
@RestController
public class VouchersInternalController implements VouchersApi {

  private final VoucherScanService scans;

  VouchersInternalController(VoucherScanService scans) {
    this.scans = scans;
  }

  @Override
  public ResponseEntity<RedeemResult> redeemVoucher(
      RedeemRequest redeemRequest, String idempotencyKey) {
    ScanResult result =
        scans.redeem(redeemRequest.getQrToken(), redeemRequest.getPartnerId(), idempotencyKey);
    return ResponseEntity.ok(
        new RedeemResult(
            result.voucherId(),
            result.rewardId(),
            result.rewardTitle(),
            result.pointsSpent(),
            result.issuedAt().atOffset(ZoneOffset.UTC),
            result.usedAt().atOffset(ZoneOffset.UTC)));
  }
}
