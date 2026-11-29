package ro.upb.traveler.tourist.account;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything the database holds about one tourist, as the export reads it. A voucher has no token
 * hash and a device token is masked in the document, see {@link ExportBuilder}.
 */
record ExportData(
    Account account,
    Profile profile,
    List<LedgerEntry> pointsLedger,
    List<Claim> claims,
    List<Route> routes,
    List<Voucher> vouchers,
    List<Location> locations,
    List<DeviceToken> deviceTokens) {

  record Account(UUID id, String status, Instant createdAt, Instant lastLoginAt) {}

  record Profile(
      String firstName,
      String lastName,
      String phone,
      Instant phoneVerifiedAt,
      Instant ageConfirmedAt,
      String language,
      int pointsBalance) {}

  record LedgerEntry(
      int delta,
      String reason,
      UUID attractionId,
      UUID routeId,
      UUID voucherId,
      Instant createdAt) {}

  record Claim(
      UUID attractionId, Instant claimedAt, int pointsAwarded, String source, Double distanceM) {}

  record Route(
      UUID id,
      int targetMinutes,
      String status,
      String routeDate,
      Integer bonusPoints,
      List<Stop> stops) {}

  record Stop(int position, UUID attractionId, String name, int points) {}

  record Voucher(
      UUID id,
      UUID rewardId,
      UUID partnerId,
      String rewardTitle,
      String partnerName,
      String partnerAddress,
      int pointsSpent,
      Instant issuedAt,
      Instant expiresAt,
      Instant usedAt) {}

  record Location(double latitude, double longitude, double accuracyM, Instant recordedAt) {}

  record DeviceToken(
      UUID id, String platform, String token, Instant createdAt, Instant lastUsedAt) {}
}
