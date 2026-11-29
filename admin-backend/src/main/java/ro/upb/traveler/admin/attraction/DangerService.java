package ro.upb.traveler.admin.attraction;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.model.DangerRequest;
import ro.upb.traveler.admin.touristclient.model.DangerResult;

/**
 * Sets or clears the danger flag (US-09). The flag is saved first (one transaction: version bump
 * and audit row {@code attraction.danger}, see {@link AttractionService#changeDanger}); only then
 * the tourist backend is called, outside any transaction, so a slow or dead tourist backend never
 * holds a database connection or undoes the flag. When the call fails the answer says {@code
 * pending}: the flag is stored, and the tourist backend finds it in the catalogue within a minute
 * (check-ins blocked, routes, points and pushes included).
 */
@Service
public class DangerService {

  private static final Logger log = LoggerFactory.getLogger(DangerService.class);

  private final AttractionService attractions;
  private final AttractionsApi tourist;

  public DangerService(AttractionService attractions, AttractionsApi tourist) {
    this.attractions = attractions;
    this.tourist = tourist;
  }

  public DangerResponse apply(UUID id, DangerInput input, StaffUser actor) {
    Attraction saved = attractions.changeDanger(id, input, actor);
    DangerResponse.Propagation propagation;
    try {
      DangerResult result =
          tourist.applyDangerFlag(
              id,
              new DangerRequest()
                  .dangerFlag(saved.dangerFlag())
                  .dangerMessage(saved.dangerMessage())
                  .dangerRadiusM(saved.dangerRadiusM()),
              // One key per saved state, so a retry of this exact change is the same operation.
              "danger-" + id + "-" + saved.version());
      propagation =
          DangerResponse.Propagation.immediate(
              result.getAffectedTourists(), result.getPointsAwarded());
    } catch (RuntimeException e) {
      log.warn(
          "The flag of attraction {} is saved, but the tourist backend could not apply it now"
              + " (pending): {}",
          id,
          e.toString());
      propagation = DangerResponse.Propagation.pending();
    }
    return new DangerResponse(AttractionResponse.of(saved), propagation);
  }
}
