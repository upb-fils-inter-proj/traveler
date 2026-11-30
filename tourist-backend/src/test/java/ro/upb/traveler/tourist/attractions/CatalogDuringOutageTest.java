package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.KeyPair;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.resilience.AdminOutage;

/**
 * The last-known copy of the attractions while the admin backend is down: the real client with its
 * timeouts and its circuit breaker, against a server that hangs or refuses. GET /attractions and
 * the check-in (which reads the same catalogue) keep working, within 2 seconds, with the breaker
 * closed and with it open.
 */
class CatalogDuringOutageTest {

  private static final Duration TWO_SECONDS = Duration.ofSeconds(2);

  private final UUID attractionId = UUID.randomUUID();
  private final CatalogAttraction attraction =
      new CatalogAttraction(
          attractionId,
          "open",
          45.36,
          25.54,
          10,
          15,
          false,
          null,
          100,
          1,
          null,
          "Peles",
          "d",
          null);
  private final Catalog last = new Catalog(7, List.of(attraction));
  private final CatalogCache cache = mock(CatalogCache.class);
  private AdminOutage outage;

  @AfterEach
  void stop() {
    if (outage != null) {
      outage.close();
    }
  }

  private AttractionCatalogService catalogue(AdminOutage down) {
    outage = down;
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.fresh(Language.EN)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(cache.last(Language.EN)).thenReturn(Optional.of(last));
    // No retry backoff here, so that every request reaches the client and the breaker.
    return new AttractionCatalogService(down.client(), cache, Duration.ZERO);
  }

  private static Duration time(Runnable action) {
    long start = System.nanoTime();
    action.run();
    return Duration.ofNanos(System.nanoTime() - start);
  }

  @Test
  void aHangingAdminBackendIsAnsweredFromTheLastCopyWithin2SecondsAndTheBreakerOpens() {
    AttractionCatalogService service = catalogue(AdminOutage.hanging());

    // The first calls wait for the read timeout, but never longer than 2 seconds.
    for (int i = 0; i < 3; i++) {
      assertThat(time(() -> assertThat(service.get(Language.RO)).isSameAs(last)))
          .isLessThan(TWO_SECONDS);
    }
    assertThat(outage.breakerIsOpen()).isTrue();
    int reached = outage.requests();

    // Open: no connection, no waiting.
    Duration openCalls =
        time(() -> {
          for (int i = 0; i < 50; i++) {
            assertThat(service.get(Language.RO)).isSameAs(last);
          }
        });
    assertThat(openCalls).isLessThan(Duration.ofMillis(500));
    assertThat(outage.requests()).isEqualTo(reached);
    verify(cache, never()).put(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void anAdminBackendThatRefusesConnectionsIsAnsweredFromTheLastCopyAtOnce() {
    AttractionCatalogService service = catalogue(AdminOutage.refusing());

    Duration took =
        time(() -> {
          for (int i = 0; i < 10; i++) {
            assertThat(service.get(Language.EN)).isSameAs(last);
          }
        });

    assertThat(took).isLessThan(TWO_SECONDS);
    assertThat(outage.breakerIsOpen()).isTrue();
  }

  @Test
  void theAttractionListIsServedWithTheBreakerOpen() {
    AttractionCatalogService service = catalogue(AdminOutage.refusing());
    for (int i = 0; i < 5; i++) {
      service.get(Language.RO);
    }
    assertThat(outage.breakerIsOpen()).isTrue();
    ClaimRepository claims = mock(ClaimRepository.class);
    UUID user = UUID.randomUUID();
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    AttractionService attractions =
        new AttractionService(service, claims, mock(DistanceRepository.class));

    Duration took =
        time(() -> {
          var answer = attractions.list(user, Language.RO, null, null);
          assertThat(answer).isPresent();
          assertThat(answer.get().attractions()).extracting(AttractionDto::name).contains("Peles");
        });

    assertThat(took).isLessThan(TWO_SECONDS);
  }

  @Test
  void aCheckInWorksWithTheBreakerOpen() {
    AttractionCatalogService service = catalogue(AdminOutage.refusing());
    for (int i = 0; i < 5; i++) {
      service.get(Language.RO);
    }
    assertThat(outage.breakerIsOpen()).isTrue();

    KeyPair keys = QrTokens.newKeyPair();
    UserFixture user = new UserFixture();
    ClaimRepository claims = mock(ClaimRepository.class);
    when(claims.claimedAttractionIds(user.id)).thenReturn(Set.of());
    DistanceRepository distances = mock(DistanceRepository.class);
    when(distances.distances(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(Map.of(attractionId, 12.0));
    ClaimRecorder recorder = mock(ClaimRecorder.class);
    ClaimResult result = new ClaimResult(attractionId, 10, 10, java.time.Instant.now());
    when(recorder.record(user.id, attraction, 12.0)).thenReturn(result);
    ClaimService claimService =
        new ClaimService(
            new QrTokenVerifier(keys.getPublic()),
            service,
            claims,
            distances,
            recorder,
            mock(ro.upb.traveler.tourist.routes.RouteTracker.class));

    ClaimResult claimed =
        claimService.claim(
            new CurrentUser(user.id, AccountStatus.ACTIVE),
            new ClaimRequest(QrTokens.sign(keys.getPrivate(), attractionId, 1), 45.36, 25.54, 5.0));

    assertThat(claimed).isSameAs(result);
  }

  private static final class UserFixture {
    final UUID id = UUID.randomUUID();
  }

  @Test
  void withNoLastCopyAtAllTheRequestFailsFastInsteadOfHanging() {
    outage = AdminOutage.refusing();
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.empty());
    AttractionCatalogService service =
        new AttractionCatalogService(outage.client(), cache, Duration.ZERO);

    assertThat(
            time(() -> {
              try {
                service.get(Language.RO);
              } catch (CatalogUnavailableException expected) {
                // The caller answers 503.
              }
            }))
        .isLessThan(TWO_SECONDS);
  }
}
