package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reads stats_reward_daily. Every query is for one store. */
public interface StatisticsRepository {

  /** Redemptions and points per reward of the store, in the days (both included). */
  List<StoreStatisticsResponse.RewardTotal> rewardTotals(
      UUID partnerId, LocalDate from, LocalDate to);

  /**
   * Redemptions per day of the store, in the days (both included); days without rows are absent.
   */
  Map<LocalDate, Integer> redemptionsPerDay(UUID partnerId, LocalDate from, LocalDate to);
}
