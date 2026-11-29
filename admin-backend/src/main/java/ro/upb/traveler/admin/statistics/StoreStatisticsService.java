package ro.upb.traveler.admin.statistics;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * The statistics of the partner's own store (AC: partners see only their own store's data). The
 * store comes from the signed-in account, never from the request, and every query is for that
 * store.
 */
@Service
public class StoreStatisticsService {

  /** Days are calendar days in Romania, like the rows of stats_reward_daily. */
  static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");

  public static final int DEFAULT_DAYS = 30;
  public static final int MAX_DAYS = 366;

  private final PartnerRepository partners;
  private final StatisticsRepository statistics;
  private final Clock clock;

  public StoreStatisticsService(
      PartnerRepository partners, StatisticsRepository statistics, Clock clock) {
    this.partners = partners;
    this.statistics = statistics;
    this.clock = clock;
  }

  /**
   * @param from first day, included; default: {@value #DEFAULT_DAYS} days up to {@code to}
   * @param to last day, included; default: today
   * @throws org.springframework.web.ErrorResponseException 404 {@code NO_STORE}; 400 when {@code
   *     from} is after {@code to} or the range is above {@value #MAX_DAYS} days
   */
  public StoreStatisticsResponse myStatistics(LocalDate from, LocalDate to, StaffUser actor) {
    Partner store = PartnerService.requireStore(partners, actor);
    LocalDate last = to != null ? to : LocalDate.now(clock.withZone(ZONE));
    LocalDate first = from != null ? from : last.minusDays(DEFAULT_DAYS - 1L);
    if (first.isAfter(last)) {
      throw ApiErrors.invalid("from", "must not be after to");
    }
    if (ChronoUnit.DAYS.between(first, last) + 1 > MAX_DAYS) {
      throw ApiErrors.invalid("to", "the range must not be longer than " + MAX_DAYS + " days");
    }
    Map<LocalDate, Integer> perDay = statistics.storeRedemptionsPerDay(store.id(), first, last);
    List<StoreStatisticsResponse.Day> days = new ArrayList<>();
    for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
      days.add(new StoreStatisticsResponse.Day(day, perDay.getOrDefault(day, 0)));
    }
    return new StoreStatisticsResponse(
        first, last, statistics.storeRewardTotals(store.id(), first, last), days);
  }
}
