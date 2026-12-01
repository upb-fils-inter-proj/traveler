package ro.upb.traveler.tourist.danger;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.attractions.InvalidRequestException;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.Feature;
import ro.upb.traveler.tourist.features.RequiresFeature;

/** The safety alerts of the active route, polled by the app. */
@RestController
class AlertController {

  private final AlertService alerts;

  AlertController(AlertService alerts) {
    this.alerts = alerts;
  }

  /**
   * The alerts flagged after {@code since} (an ISO instant; everything current when left out) for
   * the attractions on the active route; 204 when there is no active route.
   */
  @GetMapping("/routes/current/alerts")
  @RequiresFeature(Feature.ALERTS)
  ResponseEntity<AlertsDto> alerts(CurrentUser user, @RequestParam(required = false) String since) {
    Instant parsed = null;
    if (since != null && !since.isBlank()) {
      try {
        parsed = Instant.parse(since);
      } catch (DateTimeParseException e) {
        throw new InvalidRequestException("since must be an ISO-8601 instant");
      }
    }
    return alerts
        .alerts(user.id(), parsed)
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.noContent().build());
  }
}
