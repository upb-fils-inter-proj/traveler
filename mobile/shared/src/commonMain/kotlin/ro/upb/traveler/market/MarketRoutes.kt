package ro.upb.traveler.market

/** Route of the voucher screen (the QR code), opened after a redemption and from the voucher list. */
const val VOUCHER_ROUTE = "voucher"

const val VOUCHER_ID_ARG = "id"

/** The pattern that is registered in the navigation graph. */
const val VOUCHER_ROUTE_PATTERN = "$VOUCHER_ROUTE/{$VOUCHER_ID_ARG}"

fun voucherRoute(voucherId: String) = "$VOUCHER_ROUTE/$voucherId"
