package ro.upb.traveler.tourist.rewards;

/** The result of a redemption: the voucher, the balance after it and whether it is a retry. */
record Redemption(Voucher voucher, int pointsBalance, boolean replayed) {}
