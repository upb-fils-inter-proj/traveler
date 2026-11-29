package ro.upb.traveler.admin.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.statistics.StatisticsRepository.RedemptionDay;
import ro.upb.traveler.admin.statistics.StatisticsRepository.RewardTotals;
import ro.upb.traveler.admin.statistics.StatisticsRepository.RouteDay;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository.Row;

class StatisticsServiceTest {

  /** 22:30 UTC on 29 November: it is already 30 November in Bucharest. */
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-29T22:30:00Z"), ZoneId.of("UTC"));

  private final InMemoryStatisticsRepository repository = new InMemoryStatisticsRepository();
  private final StatisticsService service = new StatisticsService(repository, CLOCK);
  private final UUID castle = UUID.randomUUID();
  private final UUID church = UUID.randomUUID();

  private static LocalDate d(String day) {
    return LocalDate.parse(day);
  }

  private static void assertStatus(Runnable call, HttpStatus status) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            ErrorResponseException.class, e -> assertThat(e.getStatusCode()).isEqualTo(status));
  }

  @Test
  void theDefaultRangeIsTheLast30DaysEndingOnTheBucharestDay() {
    var response = service.statistics(null, null, null);

    assertThat(response.to()).isEqualTo(d("2026-11-30"));
    assertThat(response.from()).isEqualTo(d("2026-11-01"));
    assertThat(response.days()).hasSize(30);
  }

  @Test
  void everyDayOfTheRangeIsListedWithZerosWhereNothingHappened() {
    repository.attraction(castle, "Castle");
    repository.attractionRows.add(new Row(castle, d("2026-11-11"), 4, 2));
    repository.attractionRows.add(new Row(castle, d("2026-11-14"), 1, 0));

    var response = service.statistics(null, d("2026-11-10"), d("2026-11-15"));

    assertThat(response.days())
        .extracting(StatisticsResponse.DayStats::day)
        .containsExactly(
            d("2026-11-10"),
            d("2026-11-11"),
            d("2026-11-12"),
            d("2026-11-13"),
            d("2026-11-14"),
            d("2026-11-15"));
    assertThat(response.days())
        .extracting(StatisticsResponse.DayStats::claims)
        .containsExactly(0L, 4L, 0L, 0L, 1L, 0L);
    assertThat(response.days())
        .extracting(StatisticsResponse.DayStats::routeInclusions)
        .containsExactly(0L, 2L, 0L, 0L, 0L, 0L);
  }

  @Test
  void aRangeWithoutDataIsAllZeros() {
    var response = service.statistics(null, d("2026-01-01"), d("2026-01-03"));

    assertThat(response.attractions()).isEmpty();
    assertThat(response.days()).hasSize(3);
    assertThat(response.totals()).isEqualTo(new StatisticsResponse.Totals(0, 0, 0, 0, 0, 0));
  }

  @Test
  void aSingleDayRangeIsAllowed() {
    assertThat(service.statistics(null, d("2026-11-10"), d("2026-11-10")).days()).hasSize(1);
  }

  @Test
  void totalsAddUpTheDaysAndTheAttractionsListTheirOwnTotals() {
    repository.attraction(castle, "Castle");
    repository.attraction(church, "Church");
    repository.attractionRows.add(new Row(castle, d("2026-11-10"), 4, 2));
    repository.attractionRows.add(new Row(church, d("2026-11-10"), 1, 5));
    repository.attractionRows.add(new Row(castle, d("2026-11-12"), 3, 0));
    repository.attractionRows.add(new Row(castle, d("2026-10-01"), 99, 99));
    repository.redemptionDays.add(new RedemptionDay(d("2026-11-12"), 2, 300));
    repository.routeDays.add(new RouteDay(d("2026-11-10"), 6, 4));

    var response = service.statistics(null, d("2026-11-10"), d("2026-11-12"));

    assertThat(response.attractions())
        .containsExactly(
            new StatisticsResponse.AttractionStats(castle, "Castle", 7, 2),
            new StatisticsResponse.AttractionStats(church, "Church", 1, 5));
    assertThat(response.days().get(0))
        .isEqualTo(new StatisticsResponse.DayStats(d("2026-11-10"), 5, 7, 0, 6, 4));
    assertThat(response.totals()).isEqualTo(new StatisticsResponse.Totals(8, 7, 2, 300, 6, 4));
  }

  @Test
  void theAttractionFilterNarrowsClaimsAndInclusionsButNotRedemptions() {
    repository.attraction(castle, "Castle");
    repository.attraction(church, "Church");
    repository.attractionRows.add(new Row(castle, d("2026-11-10"), 4, 2));
    repository.attractionRows.add(new Row(church, d("2026-11-10"), 1, 5));
    repository.redemptionDays.add(new RedemptionDay(d("2026-11-10"), 1, 100));

    var response = service.statistics(church, d("2026-11-10"), d("2026-11-10"));

    assertThat(response.attractions())
        .containsExactly(new StatisticsResponse.AttractionStats(church, "Church", 1, 5));
    assertThat(response.totals()).isEqualTo(new StatisticsResponse.Totals(1, 5, 1, 100, 0, 0));
  }

  @Test
  void anUnknownAttractionIsNotFound() {
    assertStatus(
        () -> service.statistics(UUID.randomUUID(), d("2026-11-10"), d("2026-11-12")),
        HttpStatus.NOT_FOUND);
  }

  @Test
  void aRangeOf366DaysIsAllowedAnd367IsNot() {
    assertThat(service.statistics(null, d("2025-11-30"), d("2026-11-30")).days()).hasSize(366);
    assertStatus(
        () -> service.statistics(null, d("2025-11-29"), d("2026-11-30")), HttpStatus.BAD_REQUEST);
    assertStatus(() -> service.rewards(d("2025-11-29"), d("2026-11-30")), HttpStatus.BAD_REQUEST);
  }

  @Test
  void aBackwardsRangeIsRejected() {
    assertStatus(
        () -> service.statistics(null, d("2026-11-12"), d("2026-11-10")), HttpStatus.BAD_REQUEST);
    assertStatus(() -> service.rewards(d("2026-12-01"), null), HttpStatus.BAD_REQUEST);
  }

  @Test
  void aMissingFromEndsAnExplicitToAnd30DaysBack() {
    var response = service.statistics(null, null, d("2026-06-30"));

    assertThat(response.from()).isEqualTo(d("2026-06-01"));
    assertThat(response.to()).isEqualTo(d("2026-06-30"));
  }

  @Test
  void rewardStatisticsListTheRowsAndTheirTotals() {
    UUID reward = UUID.randomUUID();
    repository.rewardTotals.add(
        new RewardTotals(reward, "Coffee", UUID.randomUUID(), "Cafe", 3, 450));
    repository.rewardTotals.add(
        new RewardTotals(reward, "Coffee", UUID.randomUUID(), "Bar", 1, 150));

    var response = service.rewards(d("2026-11-01"), d("2026-11-30"));

    assertThat(response.rewards()).hasSize(2);
    assertThat(response.totals()).isEqualTo(new RewardStatisticsResponse.Totals(4, 600));
    assertThat(response.from()).isEqualTo(d("2026-11-01"));
  }
}
