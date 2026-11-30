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

/** Summary rows kept in memory. The ranges are applied like the SQL does (inclusive). */
public class InMemoryStatisticsRepository implements StatisticsRepository {

  /** One row of stats_attraction_daily. */
  public record Row(UUID attractionId, LocalDate day, long claims, long routeInclusions) {}

  public final List<Row> attractionRows = new ArrayList<>();
  public final List<RedemptionDay> redemptionDays = new ArrayList<>();
  public final List<RouteDay> routeDays = new ArrayList<>();
  public final List<RewardTotals> rewardTotals = new ArrayList<>();
  public final List<AttractionTotals> knownAttractions = new ArrayList<>();

  private record StoreRow(
      UUID rewardId,
      String title,
      UUID partnerId,
      LocalDate day,
      int redemptions,
      int pointsSpent) {}

  private final List<StoreRow> storeRows = new ArrayList<>();

  public void reset() {
    attractionRows.clear();
    redemptionDays.clear();
    routeDays.clear();
    rewardTotals.clear();
    knownAttractions.clear();
    synchronized (this) {
      storeRows.clear();
    }
  }

  /** Adds a row of stats_reward_daily for the statistics of one store. */
  public synchronized void add(
      UUID rewardId, String title, UUID partnerId, LocalDate day, int redemptions, int points) {
    storeRows.add(new StoreRow(rewardId, title, partnerId, day, redemptions, points));
  }

  public void attraction(UUID id, String name) {
    knownAttractions.add(new AttractionTotals(id, name, 0, 0));
  }

  private static boolean in(LocalDate day, LocalDate from, LocalDate to) {
    return !day.isBefore(from) && !day.isAfter(to);
  }

  @Override
  public boolean attractionExists(UUID attractionId) {
    return knownAttractions.stream().anyMatch(a -> a.attractionId().equals(attractionId));
  }

  @Override
  public List<AttractionTotals> attractionTotals(UUID attractionId, LocalDate from, LocalDate to) {
    return knownAttractions.stream()
        .filter(a -> attractionId == null || a.attractionId().equals(attractionId))
        .map(a -> {
          var rows =
              attractionRows.stream()
                  .filter(r -> r.attractionId().equals(a.attractionId()) && in(r.day(), from, to))
                  .toList();
          return new AttractionTotals(
              a.attractionId(),
              a.name(),
              rows.stream().mapToLong(Row::claims).sum(),
              rows.stream().mapToLong(Row::routeInclusions).sum());
        })
        .toList();
  }

  @Override
  public List<AttractionDay> attractionDays(UUID attractionId, LocalDate from, LocalDate to) {
    return attractionRows.stream()
        .filter(r -> in(r.day(), from, to))
        .filter(r -> attractionId == null || r.attractionId().equals(attractionId))
        .collect(
            java.util.stream.Collectors.groupingBy(
                Row::day,
                java.util.TreeMap::new,
                java.util.stream.Collectors.collectingAndThen(
                    java.util.stream.Collectors.toList(),
                    rows ->
                        new long[] {
                          rows.stream().mapToLong(Row::claims).sum(),
                          rows.stream().mapToLong(Row::routeInclusions).sum()
                        })))
        .entrySet()
        .stream()
        .map(e -> new AttractionDay(e.getKey(), e.getValue()[0], e.getValue()[1]))
        .toList();
  }

  @Override
  public List<RedemptionDay> redemptionDays(LocalDate from, LocalDate to) {
    return redemptionDays.stream().filter(d -> in(d.day(), from, to)).toList();
  }

  @Override
  public List<RouteDay> routeDays(LocalDate from, LocalDate to) {
    return routeDays.stream().filter(d -> in(d.day(), from, to)).toList();
  }

  @Override
  public List<RewardTotals> rewardTotals(LocalDate from, LocalDate to) {
    return List.copyOf(rewardTotals);
  }

  @Override
  public synchronized List<RewardTotal> storeRewardTotals(
      UUID partnerId, LocalDate from, LocalDate to) {
    Map<UUID, int[]> sums = new LinkedHashMap<>();
    Map<UUID, String> titles = new LinkedHashMap<>();
    for (StoreRow row : storeRows) {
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
  public synchronized Map<LocalDate, Integer> storeRedemptionsPerDay(
      UUID partnerId, LocalDate from, LocalDate to) {
    Map<LocalDate, Integer> days = new TreeMap<>();
    for (StoreRow row : storeRows) {
      if (row.partnerId().equals(partnerId)
          && !row.day().isBefore(from)
          && !row.day().isAfter(to)) {
        days.merge(row.day(), row.redemptions(), Integer::sum);
      }
    }
    return days;
  }
}
