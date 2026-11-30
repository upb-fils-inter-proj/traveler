package ro.upb.traveler.tourist.rewards;

import java.time.Instant;

/** A scanned voucher was refused. Nothing was written. */
public class VoucherScanException extends RuntimeException {

  /** The {@code code} of the 409 answer, as in api/tourist-internal-api.yaml. */
  public enum Reason {
    INVALID_VOUCHER("The voucher is not valid."),
    WRONG_STORE("The voucher belongs to another store."),
    VOUCHER_EXPIRED("The voucher has expired."),
    VOUCHER_USED("The voucher was already used.");

    private final String detail;

    Reason(String detail) {
      this.detail = detail;
    }

    public String detail() {
      return detail;
    }
  }

  private final Reason reason;
  private final Instant at;

  public VoucherScanException(Reason reason) {
    this(reason, null);
  }

  /** {@code at} is {@code usedAt} for VOUCHER_USED and {@code expiresAt} for VOUCHER_EXPIRED. */
  public VoucherScanException(Reason reason, Instant at) {
    super(reason.detail());
    this.reason = reason;
    this.at = at;
  }

  public Reason reason() {
    return reason;
  }

  /** When the voucher was used (VOUCHER_USED) or expired (VOUCHER_EXPIRED); else null. */
  public Instant at() {
    return at;
  }
}
