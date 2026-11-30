package ro.upb.traveler.tourist.internal;

import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.danger.DangerResult;
import ro.upb.traveler.tourist.danger.DangerService;
import ro.upb.traveler.tourist.internalapi.AttractionsApi;
import ro.upb.traveler.tourist.internalapi.model.DangerRequest;

/**
 * Operations of AttractionsApi in api/tourist-internal-api.yaml (US-09: danger flags). {@code
 * applyDangerFlag} refreshes the catalogue, awards the points of the stops of active routes in one
 * transaction and sends the pushes (see {@link DangerService}). The state is what counts, so the
 * {@code Idempotency-Key} is not stored: a repeated call changes nothing and awards nothing twice.
 */
@RestController
public class AttractionsInternalController implements AttractionsApi {

  private final DangerService danger;

  AttractionsInternalController(DangerService danger) {
    this.danger = danger;
  }

  @Override
  public ResponseEntity<ro.upb.traveler.tourist.internalapi.model.DangerResult> applyDangerFlag(
      UUID id, DangerRequest request, String idempotencyKey) {
    if (request.getDangerFlag()
        && (request.getDangerMessage() == null || request.getDangerMessage().isBlank())) {
      throw new InvalidDangerRequestException("dangerMessage is required when dangerFlag is true.");
    }
    DangerResult result =
        danger.apply(
            id, request.getDangerFlag(), request.getDangerMessage(), request.getDangerRadiusM());
    return ResponseEntity.ok(
        new ro.upb.traveler.tourist.internalapi.model.DangerResult()
            .affectedTourists(result.affectedTourists())
            .pointsAwarded(result.pointsAwarded()));
  }
}
