package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The statistics of the admin web app: aggregated numbers only. City administrators and Traveler
 * Administration may read the attraction statistics; the per-reward view is for Traveler
 * Administration. The rules are in the access table of {@code SecurityConfig}.
 */
@RestController
class StatisticsController {

  private final StatisticsService service;

  StatisticsController(StatisticsService service) {
    this.service = service;
  }

  @GetMapping("/admin/statistics")
  StatisticsResponse statistics(
      @RequestParam(required = false) UUID attractionId,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
    return service.statistics(attractionId, from, to);
  }

  @GetMapping("/admin/statistics/rewards")
  RewardStatisticsResponse rewards(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
    return service.rewards(from, to);
  }
}
