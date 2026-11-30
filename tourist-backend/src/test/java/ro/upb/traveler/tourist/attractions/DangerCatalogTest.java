package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class DangerCatalogTest {

  private final AttractionCatalogService catalogs = mock(AttractionCatalogService.class);
  private final CatalogCache cache = mock(CatalogCache.class);
  private final DangerCatalog danger = new DangerCatalog(catalogs, cache);

  private final UUID id = UUID.randomUUID();

  private CatalogAttraction attraction(String name, boolean flagged, String message, int radius) {
    return new CatalogAttraction(
        id, "open", 45.36, 25.54, 10, 15, flagged, message, radius, 1, null, name, "d", null);
  }

  private void serve(boolean flagged, String message, int radius) {
    when(catalogs.get(Language.RO))
        .thenReturn(new Catalog(5, List.of(attraction("Peleș", flagged, message, radius))));
    when(catalogs.get(Language.EN))
        .thenReturn(new Catalog(5, List.of(attraction("Peles Castle", flagged, message, radius))));
  }

  @Test
  void evictsTheCacheBeforeReadingAndReturnsTheStateWithBothNames() {
    serve(true, "Drum închis", 150);

    Optional<DangerCatalog.State> state = danger.refresh(id, true, "Drum închis", 150);

    InOrder order = inOrder(catalogs);
    order.verify(catalogs).evict();
    order.verify(catalogs).get(Language.RO);
    assertThat(state)
        .get()
        .satisfies(s -> {
          assertThat(s.nameRo()).isEqualTo("Peleș");
          assertThat(s.nameEn()).isEqualTo("Peles Castle");
          assertThat(s.flagged()).isTrue();
          assertThat(s.message()).isEqualTo("Drum închis");
          assertThat(s.radiusM()).isEqualTo(150);
          assertThat(s.lat()).isEqualTo(45.36);
        });
    verify(cache, never()).put(anyMap());
  }

  @Test
  void aStaleCopyFromAnAdminBackendThatIsDownIsPatchedAndCachedAgain() {
    serve(false, null, 100);

    Optional<DangerCatalog.State> state = danger.refresh(id, true, "Drum închis", 150);

    assertThat(state)
        .get()
        .satisfies(s -> {
          assertThat(s.flagged()).isTrue();
          assertThat(s.radiusM()).isEqualTo(150);
        });
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<Language, Catalog>> put = ArgumentCaptor.forClass(Map.class);
    verify(cache).put(put.capture());
    for (Language language : Language.values()) {
      CatalogAttraction patched = put.getValue().get(language).attractions().get(0);
      assertThat(patched.dangerFlag()).isTrue();
      assertThat(patched.dangerMessage()).isEqualTo("Drum închis");
      assertThat(patched.dangerRadiusM()).isEqualTo(150);
      assertThat(patched.pointValue()).isEqualTo(10);
    }
  }

  @Test
  void clearingPatchesAStaleFlaggedCopy() {
    serve(true, "Vechi", 150);

    Optional<DangerCatalog.State> state = danger.refresh(id, false, null, null);

    assertThat(state)
        .get()
        .satisfies(s -> {
          assertThat(s.flagged()).isFalse();
          assertThat(s.radiusM()).isEqualTo(150);
        });
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<Language, Catalog>> put = ArgumentCaptor.forClass(Map.class);
    verify(cache).put(put.capture());
    CatalogAttraction patched = put.getValue().get(Language.RO).attractions().get(0);
    assertThat(patched.dangerFlag()).isFalse();
    assertThat(patched.dangerMessage()).isNull();
  }

  @Test
  void anAttractionOutsideTheCatalogueIsEmpty() {
    when(catalogs.get(any())).thenReturn(new Catalog(5, List.of()));

    assertThat(danger.refresh(id, true, "x", null)).isEmpty();
    verify(cache, never()).put(anyMap());
  }

  @Test
  void statesListsEveryAttractionWithBothNames() {
    serve(true, "Pericol", 80);

    assertThat(danger.states())
        .singleElement()
        .satisfies(s -> {
          assertThat(s.attractionId()).isEqualTo(id);
          assertThat(s.nameEn()).isEqualTo("Peles Castle");
          assertThat(s.flagged()).isTrue();
        });
  }
}
