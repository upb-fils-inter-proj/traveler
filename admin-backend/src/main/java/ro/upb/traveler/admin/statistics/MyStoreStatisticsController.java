package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.security.StaffAuthentication;

/** The statistics of the partner's own store: role partner only, and no store id in the request. */
@RestController
@RequestMapping("/admin/my-store/statistics")
class MyStoreStatisticsController {

  private final StoreStatisticsService statistics;

  MyStoreStatisticsController(StoreStatisticsService statistics) {
    this.statistics = statistics;
  }

  @GetMapping
  StoreStatisticsResponse statistics(
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
      StaffAuthentication auth) {
    return statistics.myStatistics(from, to, auth.getStaff());
  }
}
