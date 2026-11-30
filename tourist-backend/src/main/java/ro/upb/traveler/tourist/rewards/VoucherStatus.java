package ro.upb.traveler.tourist.rewards;

import com.fasterxml.jackson.annotation.JsonValue;

/** What the voucher list shows. {@code expired} is decided by the date, there is no job. */
enum VoucherStatus {
  ISSUED,
  USED,
  EXPIRED;

  @JsonValue
  String value() {
    return name().toLowerCase(java.util.Locale.ROOT);
  }
}
