package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AttractionServiceTest {

  private final AttractionCatalogService catalogs = mock(AttractionCatalogService.class);
  private final ClaimRepository claims = mock(ClaimRepository.class);
  private final DistanceRepository distances = mock(DistanceRepository.class);
  private final AttractionService service = new AttractionService(catalogs, claims, distances);

  private final UUID user = UUID.randomUUID();
  private final UUID a = UUID.randomUUID();
  private final UUID b = UUID.randomUUID();
  private final UUID closed = UUID.randomUUID();

  private void catalogVersion(long version) {
    CatalogAttraction danger =
        new CatalogAttraction(
            UUID.randomUUID(),
            "open",
            45.0,
            25.0,
            10,
            15,
            true,
            "Rockfall",
            100,
            1,
            null,
            "D",
            "d",
            null);
    when(catalogs.get(Language.RO))
        .thenReturn(
            new Catalog(
                version,
                List.of(
                    Fixtures.catalogAttraction(b, "open", "Bravo"),
                    Fixtures.catalogAttraction(a, "open", "Alfa"),
                    Fixtures.catalogAttraction(closed, "closed", "Closed"),
                    danger)));
  }

  @Test
  void returnsTheCatalogueWithTheClaimedFlagPerUserSortedByName() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of(a));

    CatalogDto dto = service.list(user, Language.RO, null, null).orElseThrow();

    assertThat(dto.attractions())
        .extracting(AttractionDto::name)
        .containsExactly("Alfa", "Bravo", "Closed", "D");
    assertThat(dto.attractions())
        .filteredOn(AttractionDto::claimed)
        .extracting(AttractionDto::id)
        .containsExactly(a);
    assertThat(dto.attractions()).extracting(AttractionDto::distanceM).containsOnlyNulls();
    assertThat(dto.attractions().get(2).status()).isEqualTo("closed");
    verifyNoInteractions(distances);
  }

  @Test
  void answers304WhenTheAppHasTheCurrentVersion() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    long version = service.list(user, Language.RO, null, null).orElseThrow().version();

    assertThat(service.list(user, Language.RO, version, null)).isEmpty();
  }

  @Test
  void aNewCatalogueVersionGivesANewAnswer() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    long old = service.list(user, Language.RO, null, null).orElseThrow().version();

    catalogVersion(6);

    assertThat(service.list(user, Language.RO, old, null)).isPresent();
  }

  @Test
  void aNewClaimChangesTheVersionEvenWhenTheCatalogueDidNot() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    long old = service.list(user, Language.RO, null, null).orElseThrow().version();

    when(claims.claimedAttractionIds(user)).thenReturn(Set.of(a));
    Optional<CatalogDto> after = service.list(user, Language.RO, old, null);

    assertThat(after).isPresent();
    assertThat(after.get().version()).isNotEqualTo(old);
    assertThat(service.list(user, Language.RO, after.get().version(), null)).isEmpty();
  }

  @Test
  void aPatchedCatalogueWithTheSameAdminVersionGivesANewAnswer() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    long old = service.list(user, Language.RO, null, null).orElseThrow().version();
    Catalog current = catalogs.get(Language.RO);

    when(catalogs.get(Language.RO))
        .thenReturn(new Catalog(current.version(), 4242, current.attractions()));
    Optional<CatalogDto> patched = service.list(user, Language.RO, old, null);

    assertThat(patched).isPresent();
    assertThat(patched.get().version() / AttractionService.CLAIMS_RANGE).isEqualTo(5);
    assertThat(service.list(user, Language.RO, patched.get().version(), null)).isEmpty();
  }

  @Test
  void theCombinedVersionIsDifferentForEveryPairOfCatalogueVersionAndClaims() {
    assertThat(AttractionService.combine(5, 0)).isNotEqualTo(AttractionService.combine(4, 999));
    assertThat(AttractionService.combine(5, 1)).isNotEqualTo(AttractionService.combine(5, 0));
    assertThat(AttractionService.combine(0, 0)).isZero();
    assertThat(AttractionService.combine(5, 7, 0)).isNotEqualTo(AttractionService.combine(5, 0, 0));
    assertThat(AttractionService.combine(5, Catalog.MAX_PATCH_TAG, 9_999))
        .isLessThan(AttractionService.combine(6, 0, 0));
  }

  @Test
  void withAPositionTheAnswerIsAlwaysCompleteAndSortedByDistance() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    long version = service.list(user, Language.RO, null, null).orElseThrow().version();
    Coordinates position = new Coordinates(45.36, 25.54);
    when(distances.distances(any(), any()))
        .thenAnswer(inv -> {
          List<CatalogAttraction> list = inv.getArgument(1);
          return Map.of(
              list.get(0).id(), 12.34,
              list.get(1).id(), 300.04,
              list.get(2).id(), 800.0,
              list.get(3).id(), 5000.0);
        });

    CatalogDto dto = service.list(user, Language.RO, version, position).orElseThrow();

    assertThat(dto.attractions())
        .extracting(AttractionDto::name)
        .containsExactly("Bravo", "Alfa", "Closed", "D");
    assertThat(dto.attractions())
        .extracting(AttractionDto::distanceM)
        .containsExactly(12.3, 300.0, 800.0, 5000.0);
  }

  @Test
  void nearbyKeepsOnlyUnclaimedOpenSafeAttractionsWithinTheRadius() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of(a));
    when(distances.distances(any(), any()))
        .thenAnswer(inv -> {
          List<CatalogAttraction> candidates = inv.getArgument(1);
          // Only b qualifies as a candidate: a is claimed, closed and the dangerous one are not
          // open or safe.
          assertThat(candidates).extracting(CatalogAttraction::id).containsExactly(b);
          return Map.of(b, 40.0);
        });

    NearbyDto near = service.nearby(user, Language.RO, new Coordinates(45.36, 25.54), null);

    assertThat(near.radiusM()).isEqualTo(50);
    assertThat(near.attractions()).extracting(AttractionDto::id).containsExactly(b);
    assertThat(near.attractions().get(0).claimed()).isFalse();
  }

  @Test
  void nearbyLeavesOutWhatIsBeyondTheRadius() {
    catalogVersion(5);
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of());
    when(distances.distances(any(), any()))
        .thenAnswer(inv -> {
          List<CatalogAttraction> candidates = inv.getArgument(1);
          return Map.of(candidates.get(0).id(), 50.1, candidates.get(1).id(), 49.9);
        });

    NearbyDto near = service.nearby(user, Language.RO, new Coordinates(45.36, 25.54), 50);

    assertThat(near.attractions()).extracting(AttractionDto::id).containsExactly(a);
  }

  @Test
  void nearbyChecksTheRadius() {
    Coordinates position = new Coordinates(45.36, 25.54);
    assertThatThrownBy(() -> service.nearby(user, Language.RO, position, 0))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.nearby(user, Language.RO, position, 1001))
        .isInstanceOf(InvalidRequestException.class);
    verifyNoInteractions(catalogs, claims, distances);
  }

  @Test
  void photoUrlPointsToTheOwnEndpointAndChangesWithTheKey() {
    CatalogAttraction withPhoto =
        new CatalogAttraction(
            a, "open", 45.0, 25.0, 10, 15, false, null, 100, 1, "k/1.webp", "A", "d", null);
    CatalogAttraction replaced =
        new CatalogAttraction(
            a, "open", 45.0, 25.0, 10, 15, false, null, 100, 1, "k/2.webp", "A", "d", null);

    String first = AttractionService.toDto(withPhoto, false, null).photoUrl();
    String second = AttractionService.toDto(replaced, false, null).photoUrl();

    assertThat(first).startsWith("/attractions/" + a + "/photo?v=");
    assertThat(second).startsWith("/attractions/" + a + "/photo?v=").isNotEqualTo(first);
    assertThat(
            AttractionService.toDto(Fixtures.catalogAttraction(a, "open", "A"), false, null)
                .photoUrl())
        .isNull();
  }

  @Test
  void photoKeyIsLookedUpInTheCatalogue() {
    CatalogAttraction withPhoto =
        new CatalogAttraction(
            a, "open", 45.0, 25.0, 10, 15, false, null, 100, 1, "k/1.webp", "A", "d", null);
    when(catalogs.get(Language.RO))
        .thenReturn(new Catalog(1, List.of(withPhoto, Fixtures.catalogAttraction(b, "open", "B"))));

    assertThat(service.photoKey(a)).contains("k/1.webp");
    assertThat(service.photoKey(b)).isEmpty();
    assertThat(service.photoKey(UUID.randomUUID())).isEmpty();
    verify(catalogs, org.mockito.Mockito.times(3)).get(Language.RO);
  }
}
