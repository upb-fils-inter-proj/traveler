package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.KeyPair;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.routes.RouteTracker;

/** The order of the checks of a claim, with every collaborator replaced. */
class ClaimServiceTest {

  private final KeyPair keys = QrTokens.newKeyPair();
  private final UUID id = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final AttractionCatalogService catalogs = mock(AttractionCatalogService.class);
  private final ClaimRepository claims = mock(ClaimRepository.class);
  private final DistanceRepository distances = mock(DistanceRepository.class);
  private final ClaimRecorder recorder = mock(ClaimRecorder.class);
  private final RouteTracker routes = mock(RouteTracker.class);
  private ClaimService service;
  private final CurrentUser user = new CurrentUser(userId, AccountStatus.ACTIVE);

  @BeforeEach
  void setUp() {
    service =
        new ClaimService(
            new QrTokenVerifier(keys.getPublic()), catalogs, claims, distances, recorder, routes);
    serve(attraction("open", false, 1));
    when(claims.claimedAttractionIds(userId)).thenReturn(Set.of());
    nearBy(10);
  }

  private CatalogAttraction attraction(String status, boolean danger, int qrVersion) {
    return new CatalogAttraction(
        id, status, 45.36, 25.54, 10, 15, danger, null, 100, qrVersion, null, "n", "d", null);
  }

  private void serve(CatalogAttraction attraction) {
    when(catalogs.get(Language.RO)).thenReturn(new Catalog(1, List.of(attraction)));
  }

  private void nearBy(double meters) {
    when(distances.distances(any(), any())).thenReturn(Map.of(id, meters));
  }

  private ClaimRequest request(int qrVersion, double accuracy) {
    return new ClaimRequest(
        QrTokens.sign(keys.getPrivate(), id, qrVersion), 45.36, 25.54, accuracy);
  }

  private void assertRefused(CurrentUser who, ClaimRequest request, ClaimError expected) {
    assertThatThrownBy(() -> service.claim(who, request))
        .isInstanceOfSatisfying(
            ClaimException.class, e -> assertThat(e.error()).isEqualTo(expected));
    verify(recorder, never()).record(any(), any(), anyDouble());
  }

  @Test
  void aValidClaimIsRecordedWithTheMeasuredDistance() {
    ClaimResult result = new ClaimResult(id, 10, 10, Instant.now());
    when(recorder.record(userId, attraction("open", false, 1), 10)).thenReturn(result);
    assertThat(service.claim(user, request(1, 5))).isSameAs(result);
  }

  @Test
  void withoutAKeyTheAnswerIsNotConfigured() {
    service =
        new ClaimService(
            new QrTokenVerifier((String) null), catalogs, claims, distances, recorder, routes);
    assertRefused(user, request(1, 5), ClaimError.QR_NOT_CONFIGURED);
  }

  @Test
  void aForgedTokenIsInvalid() {
    String forged = QrTokens.sign(QrTokens.newKeyPair().getPrivate(), id, 1);
    assertRefused(user, new ClaimRequest(forged, 45.36, 25.54, 5.0), ClaimError.INVALID_CODE);
  }

  @Test
  void anUnknownOrRemovedAttractionIsInvalid() {
    when(catalogs.get(Language.RO)).thenReturn(new Catalog(1, List.of()));
    assertRefused(user, request(1, 5), ClaimError.INVALID_CODE);
  }

  @Test
  void anOldQrVersionIsInvalid() {
    serve(attraction("open", false, 2));
    assertRefused(user, request(1, 5), ClaimError.INVALID_CODE);
  }

  @Test
  void invalidCodeComesBeforeEveryOtherCheck() {
    serve(attraction("closed", true, 2));
    when(claims.claimedAttractionIds(userId)).thenReturn(Set.of(id));
    assertRefused(
        new CurrentUser(userId, AccountStatus.PROFILE_PENDING),
        request(1, 500),
        ClaimError.INVALID_CODE);
  }

  @Test
  void aPendingProfileIsRefusedBeforeTheAttractionChecks() {
    when(claims.claimedAttractionIds(userId)).thenReturn(Set.of(id));
    assertRefused(
        new CurrentUser(userId, AccountStatus.PROFILE_PENDING),
        request(1, 5),
        ClaimError.PROFILE_INCOMPLETE);
  }

  @Test
  void alreadyClaimedComesBeforeClosedAndDangerous() {
    serve(attraction("closed", true, 1));
    when(claims.claimedAttractionIds(userId)).thenReturn(Set.of(id));
    assertRefused(user, request(1, 500), ClaimError.ALREADY_CLAIMED);
  }

  @Test
  void closedComesBeforeDangerous() {
    serve(attraction("closed", true, 1));
    assertRefused(user, request(1, 500), ClaimError.CLOSED);
  }

  @Test
  void dangerousComesBeforeTheGpsChecks() {
    serve(attraction("open", true, 1));
    nearBy(500);
    assertRefused(user, request(1, 500), ClaimError.DANGEROUS);
  }

  @Test
  void weakGpsComesBeforeDistance() {
    nearBy(500);
    assertRefused(user, request(1, 50.1), ClaimError.WEAK_GPS);
  }

  @Test
  void theLimitsAreInclusive() {
    nearBy(50);
    when(recorder.record(any(), any(), anyDouble()))
        .thenReturn(new ClaimResult(id, 10, 10, Instant.now()));
    assertThat(service.claim(user, request(1, 50))).isNotNull();
  }

  @Test
  void tooFarIsRefused() {
    nearBy(50.5);
    assertRefused(user, request(1, 5), ClaimError.TOO_FAR);
  }

  @Test
  void aBadBodyIsA400NotAClaimError() {
    assertThatThrownBy(() -> service.claim(user, new ClaimRequest("x", 95.0, 25.0, 5.0)))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.claim(user, new ClaimRequest("x", 45.0, 25.0, null)))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.claim(user, new ClaimRequest(" ", 45.0, 25.0, 5.0)))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aClosedStopOfTheActiveRouteCanStillBeClaimed() {
    serve(attraction("closed", false, 1));
    when(routes.isActiveStop(userId, id)).thenReturn(true);
    ClaimResult result = new ClaimResult(id, 10, 10, Instant.now());
    when(recorder.record(userId, attraction("closed", false, 1), 10)).thenReturn(result);
    assertThat(service.claim(user, request(1, 5))).isSameAs(result);
  }

  @Test
  void aClosedAttractionOffTheRouteIsStillClosed() {
    serve(attraction("closed", false, 1));
    when(routes.isActiveStop(userId, id)).thenReturn(false);
    assertRefused(user, request(1, 5), ClaimError.CLOSED);
  }

  @Test
  void aDangerousStopIsRefusedEvenOnTheRoute() {
    serve(attraction("closed", true, 1));
    when(routes.isActiveStop(userId, id)).thenReturn(true);
    assertRefused(user, request(1, 5), ClaimError.DANGEROUS);
  }

  @Test
  void theQrVersionStillAppliesToAClosedStop() {
    serve(attraction("closed", false, 2));
    when(routes.isActiveStop(userId, id)).thenReturn(true);
    assertRefused(user, request(1, 5), ClaimError.INVALID_CODE);
  }
}
