package ro.upb.traveler.admin.testsupport;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import ro.upb.traveler.admin.statistics.StatisticsRepository;
import ro.upb.traveler.admin.statistics.StoreStatisticsResponse.RewardTotal;

/** The rows of stats_reward_daily in memory. */
public class InMemoryStatisticsRepository implements StatisticsRepository {

  private record Row(
      UUID rewardId,
      String title,
      UUID partnerId,
      LocalDate day,
      int redemptions,
      int pointsSpent) {}

  private final List<Row> rows = new ArrayList<>();

  public synchronized void reset() {
    rows.clear();
  }

  public synchronized void add(
      UUID rewardId, String title, UUID partnerId, LocalDate day, int redemptions, int points) {
    rows.add(new Row(rewardId, title, partnerId, day, redemptions, points));
  }

  @Override
  public synchronized List<RewardTotal> rewardTotals(UUID partnerId, LocalDate from, LocalDate to) {
    Map<UUID, int[]> sums = new LinkedHashMap<>();
    Map<UUID, String> titles = new LinkedHashMap<>();
    for (Row row : rows) {
      if (row.partnerId().equals(partnerId)
          && !row.day().isBefore(from)
          && !row.day().isAfter(to)) {
        int[] sum = sums.computeIfAbsent(row.rewardId(), k -> new int[2]);
        sum[0] += row.redemptions();
        sum[1] += row.pointsSpent();
        titles.put(row.rewardId(), row.title());
      }
    }
    return sums.entrySet().stream()
        .map(e ->
            new RewardTotal(e.getKey(), titles.get(e.getKey()), e.getValue()[0], e.getValue()[1]))
        .sorted(
            Comparator.comparingInt(RewardTotal::redemptions)
                .reversed()
                .thenComparing(RewardTotal::title)
                .thenComparing(RewardTotal::rewardId))
        .toList();
  }

  @Override
  public synchronized Map<LocalDate, Integer> redemptionsPerDay(
      UUID partnerId, LocalDate from, LocalDate to) {
    Map<LocalDate, Integer> days = new TreeMap<>();
    for (Row row : rows) {
      if (row.partnerId().equals(partnerId)
          && !row.day().isBefore(from)
          && !row.day().isAfter(to)) {
        days.merge(row.day(), row.redemptions(), Integer::sum);
      }
    }
    return days;
  }
}
