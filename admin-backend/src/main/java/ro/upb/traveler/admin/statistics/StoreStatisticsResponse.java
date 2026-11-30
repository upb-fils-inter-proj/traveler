package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The redemptions of one store between two days (both included): per reward, and per day. The days
 * are calendar days in Romania.
 */
public record StoreStatisticsResponse(
    LocalDate from, LocalDate to, List<RewardTotal> rewards, List<Day> days) {

  public record RewardTotal(UUID rewardId, String title, int redemptions, int pointsSpent) {}

  public record Day(LocalDate day, int redemptions) {}
}
