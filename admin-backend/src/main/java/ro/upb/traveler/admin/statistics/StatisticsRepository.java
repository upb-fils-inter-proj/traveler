package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads the summary tables of the statistics (stats_attraction_daily, stats_reward_daily,
 * stats_routes_daily). Only sums: nothing here reaches a user. Ranges are inclusive on both days.
 * The store methods serve the partner's own-store statistics: every query is for one store.
 */
public interface StatisticsRepository {

  /** Claims and route inclusions of one attraction (or of all) in a day. */
  record AttractionDay(LocalDate day, long claims, long routeInclusions) {}

  record RedemptionDay(LocalDate day, long redemptions, long pointsSpent) {}

  record RouteDay(LocalDate day, long generated, long completed) {}

  record AttractionTotals(UUID attractionId, String name, long claims, long routeInclusions) {}

  record RewardTotals(
      UUID rewardId,
      String title,
      UUID partnerId,
      String storeName,
      long redemptions,
      long pointsSpent) {}

  boolean attractionExists(UUID attractionId);

  /**
   * Totals per attraction. For all attractions: the ones that are not removed and the removed ones
   * with activity in the range, also when they have none; for one attraction: that attraction.
   * Ordered by name.
   */
  List<AttractionTotals> attractionTotals(UUID attractionId, LocalDate from, LocalDate to);

  /** The days with rows, summed over the attractions (or of the one attraction). */
  List<AttractionDay> attractionDays(UUID attractionId, LocalDate from, LocalDate to);

  List<RedemptionDay> redemptionDays(LocalDate from, LocalDate to);

  List<RouteDay> routeDays(LocalDate from, LocalDate to);

  /** Redemptions per reward and store, the most redeemed first. */
  List<RewardTotals> rewardTotals(LocalDate from, LocalDate to);

  /** Redemptions and points per reward of one store, in the days (both included). */
  List<StoreStatisticsResponse.RewardTotal> storeRewardTotals(
      UUID partnerId, LocalDate from, LocalDate to);

  /**
   * Redemptions per day of one store, in the days (both included); days without rows are absent.
   */
  Map<LocalDate, Integer> storeRedemptionsPerDay(UUID partnerId, LocalDate from, LocalDate to);
}
