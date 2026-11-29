package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Aggregated numbers only (AC-54): counts per attraction and per day, never a user. */
public record StatisticsResponse(
    LocalDate from,
    LocalDate to,
    List<AttractionStats> attractions,
    List<DayStats> days,
    Totals totals) {

  public record AttractionStats(
      UUID attractionId, String name, long claims, long routeInclusions) {}

  /**
   * One day of the range; days without events are included with zeros. Redemptions are not tied to
   * an attraction, so they count all rewards also when one attraction is selected.
   */
  public record DayStats(
      LocalDate day,
      long claims,
      long routeInclusions,
      long redemptions,
      long routesGenerated,
      long routesCompleted) {}

  public record Totals(
      long claims,
      long routeInclusions,
      long redemptions,
      long pointsSpent,
      long routesGenerated,
      long routesCompleted) {}
}
