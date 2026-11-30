package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Redemptions per reward and store in a range; only rewards with redemptions are listed. */
public record RewardStatisticsResponse(
    LocalDate from, LocalDate to, List<RewardStats> rewards, Totals totals) {

  public record RewardStats(
      UUID rewardId,
      String title,
      UUID partnerId,
      String storeName,
      long redemptions,
      long pointsSpent) {}

  public record Totals(long redemptions, long pointsSpent) {}
}
