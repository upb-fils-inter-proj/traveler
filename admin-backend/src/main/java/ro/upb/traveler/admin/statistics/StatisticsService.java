package ro.upb.traveler.admin.statistics;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * The statistics views (FR-14, AC-53). Everything is summed from the daily summary tables, so the
 * work depends on the number of days and attractions, not on the number of events. Days are
 * Europe/Bucharest calendar days, like the tables.
 */
@Service
public class StatisticsService {

  /** The last 30 days, today included, when the range is not given. */
  static final int DEFAULT_DAYS = 30;

  static final int MAX_DAYS = 366;

  private static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");

  private final StatisticsRepository repository;
  private final Clock clock;

  @Autowired
  StatisticsService(StatisticsRepository repository) {
    this(repository, Clock.system(ZONE));
  }

  StatisticsService(StatisticsRepository repository, Clock clock) {
    this.repository = repository;
    this.clock = clock;
  }

  /**
   * @param attractionId optional: only this attraction's claims and route inclusions
   * @param from first day, inclusive; default 29 days before {@code to}
   * @param to last day, inclusive; default today
   * @throws org.springframework.web.ErrorResponseException 400 for an invalid range, 404 for an
   *     unknown attraction
   */
  public StatisticsResponse statistics(UUID attractionId, LocalDate from, LocalDate to) {
    LocalDate[] range = range(from, to);
    LocalDate start = range[0];
    LocalDate end = range[1];
    if (attractionId != null && !repository.attractionExists(attractionId)) {
      throw ApiErrors.notFound("The attraction does not exist.");
    }

    Map<LocalDate, StatisticsRepository.AttractionDay> attractionDays = new HashMap<>();
    repository
        .attractionDays(attractionId, start, end)
        .forEach(d -> attractionDays.put(d.day(), d));
    Map<LocalDate, StatisticsRepository.RedemptionDay> redemptionDays = new HashMap<>();
    repository.redemptionDays(start, end).forEach(d -> redemptionDays.put(d.day(), d));
    Map<LocalDate, StatisticsRepository.RouteDay> routeDays = new HashMap<>();
    repository.routeDays(start, end).forEach(d -> routeDays.put(d.day(), d));

    List<StatisticsResponse.DayStats> days = new ArrayList<>();
    long claims = 0;
    long inclusions = 0;
    long redemptions = 0;
    long points = 0;
    long generated = 0;
    long completed = 0;
    for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
      var a = attractionDays.get(day);
      var r = redemptionDays.get(day);
      var route = routeDays.get(day);
      long dayClaims = a == null ? 0 : a.claims();
      long dayInclusions = a == null ? 0 : a.routeInclusions();
      long dayRedemptions = r == null ? 0 : r.redemptions();
      long dayGenerated = route == null ? 0 : route.generated();
      long dayCompleted = route == null ? 0 : route.completed();
      days.add(
          new StatisticsResponse.DayStats(
              day, dayClaims, dayInclusions, dayRedemptions, dayGenerated, dayCompleted));
      claims += dayClaims;
      inclusions += dayInclusions;
      redemptions += dayRedemptions;
      points += r == null ? 0 : r.pointsSpent();
      generated += dayGenerated;
      completed += dayCompleted;
    }

    List<StatisticsResponse.AttractionStats> attractions =
        repository.attractionTotals(attractionId, start, end).stream()
            .map(t ->
                new StatisticsResponse.AttractionStats(
                    t.attractionId(), t.name(), t.claims(), t.routeInclusions()))
            .toList();
    return new StatisticsResponse(
        start,
        end,
        attractions,
        days,
        new StatisticsResponse.Totals(
            claims, inclusions, redemptions, points, generated, completed));
  }

  public RewardStatisticsResponse rewards(LocalDate from, LocalDate to) {
    LocalDate[] range = range(from, to);
    List<RewardStatisticsResponse.RewardStats> rewards =
        repository.rewardTotals(range[0], range[1]).stream()
            .map(t ->
                new RewardStatisticsResponse.RewardStats(
                    t.rewardId(),
                    t.title(),
                    t.partnerId(),
                    t.storeName(),
                    t.redemptions(),
                    t.pointsSpent()))
            .toList();
    long redemptions =
        rewards.stream().mapToLong(RewardStatisticsResponse.RewardStats::redemptions).sum();
    long points =
        rewards.stream().mapToLong(RewardStatisticsResponse.RewardStats::pointsSpent).sum();
    return new RewardStatisticsResponse(
        range[0], range[1], rewards, new RewardStatisticsResponse.Totals(redemptions, points));
  }

  /** The inclusive range, with the defaults applied; 400 when it is backwards or above 366 days. */
  private LocalDate[] range(LocalDate from, LocalDate to) {
    LocalDate end = to != null ? to : LocalDate.ofInstant(clock.instant(), ZONE);
    LocalDate start = from != null ? from : end.minusDays(DEFAULT_DAYS - 1L);
    if (start.isAfter(end)) {
      throw ApiErrors.invalid("from", "must not be after 'to'");
    }
    if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
      throw ApiErrors.invalid("to", "the range must not be longer than " + MAX_DAYS + " days");
    }
    return new LocalDate[] {start, end};
  }
}
