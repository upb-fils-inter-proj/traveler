package ro.upb.traveler.tourist.attractions;

import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.routes.RouteTracker;

/**
 * QR check-in. The checks run in the order of the spec and the first one that fails decides:
 *
 * <ol>
 *   <li>signature and format, unknown attraction, old QR version: INVALID_CODE
 *   <li>the account must have a complete profile: PROFILE_INCOMPLETE (403); deactivated accounts
 *       never get here, the account filter answers 403 first
 *   <li>already claimed, closed (unless it is a stop of the active route, AC-70), dangerous
 *   <li>GPS accuracy above 50 m: WEAK_GPS; distance above 50 m: TOO_FAR
 * </ol>
 *
 * Then {@link ClaimRecorder} writes everything in one transaction.
 */
@Service
class ClaimService {

  static final double MAX_ACCURACY_M = 50;
  static final double MAX_DISTANCE_M = 50;

  private final QrTokenVerifier verifier;
  private final AttractionCatalogService catalogs;
  private final ClaimRepository claims;
  private final DistanceRepository distances;
  private final ClaimRecorder recorder;
  private final RouteTracker routes;

  ClaimService(
      QrTokenVerifier verifier,
      AttractionCatalogService catalogs,
      ClaimRepository claims,
      DistanceRepository distances,
      ClaimRecorder recorder,
      RouteTracker routes) {
    this.verifier = verifier;
    this.catalogs = catalogs;
    this.claims = claims;
    this.distances = distances;
    this.recorder = recorder;
    this.routes = routes;
  }

  ClaimResult claim(CurrentUser user, ClaimRequest request) {
    String token = request.token();
    Coordinates position = request.position();
    double accuracy = request.accuracy();

    if (!verifier.isConfigured()) {
      throw new ClaimException(ClaimError.QR_NOT_CONFIGURED);
    }
    QrPayload payload;
    try {
      payload = verifier.verify(token);
    } catch (InvalidQrException e) {
      throw new ClaimException(ClaimError.INVALID_CODE);
    }
    // Removed attractions are not in the catalogue, so their old codes are invalid too.
    CatalogAttraction attraction =
        find(payload).orElseThrow(() -> new ClaimException(ClaimError.INVALID_CODE));
    if (attraction.qrVersion() != payload.qrVersion()) {
      throw new ClaimException(ClaimError.INVALID_CODE);
    }

    if (user.status() != AccountStatus.ACTIVE) {
      throw new ClaimException(ClaimError.PROFILE_INCOMPLETE);
    }
    Set<java.util.UUID> claimed = claims.claimedAttractionIds(user.id());
    if (claimed.contains(attraction.id())) {
      throw new ClaimException(ClaimError.ALREADY_CLAIMED);
    }
    // AC-70: a stop of the active route stays claimable after it was closed. Danger still wins.
    if (!attraction.isOpen() && !routes.isActiveStop(user.id(), attraction.id())) {
      throw new ClaimException(ClaimError.CLOSED);
    }
    if (attraction.dangerFlag()) {
      throw new ClaimException(ClaimError.DANGEROUS);
    }
    if (accuracy > MAX_ACCURACY_M) {
      throw new ClaimException(ClaimError.WEAK_GPS);
    }
    double distance =
        distances.distances(position, java.util.List.of(attraction)).get(attraction.id());
    if (distance > MAX_DISTANCE_M) {
      throw new ClaimException(ClaimError.TOO_FAR);
    }
    return recorder.record(user.id(), attraction, distance);
  }

  private Optional<CatalogAttraction> find(QrPayload payload) {
    return catalogs.get(Language.RO).attractions().stream()
        .filter(a -> a.id().equals(payload.attractionId()))
        .findFirst();
  }
}
