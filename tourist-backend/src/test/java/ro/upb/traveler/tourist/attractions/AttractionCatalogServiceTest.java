package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.AttractionChanges;

class AttractionCatalogServiceTest {

  private final InternalApi admin = mock(InternalApi.class);
  private final CatalogCache cache = mock(CatalogCache.class);
  private final AttractionCatalogService service =
      new AttractionCatalogService(admin, cache, Duration.ZERO);

  private final Catalog last =
      new Catalog(7, List.of(Fixtures.catalogAttraction(UUID.randomUUID(), "open", "Old")));

  private static AttractionChanges adminAnswer() {
    return Fixtures.changes(9, Fixtures.open(UUID.randomUUID(), 45.0, 25.0, "Nou", "New"));
  }

  @Test
  void aFreshCopyIsServedWithoutAskingTheAdminBackend() {
    Catalog fresh = new Catalog(3, List.of());
    when(cache.fresh(Language.RO)).thenReturn(Optional.of(fresh));

    assertThat(service.get(Language.RO)).isSameAs(fresh);

    verifyNoInteractions(admin);
  }

  @Test
  void aMissFetchesEverythingAndCachesBothLanguages() {
    when(cache.fresh(Language.EN)).thenReturn(Optional.empty());
    when(admin.getAttractions(null)).thenReturn(adminAnswer());

    Catalog catalog = service.get(Language.EN);

    assertThat(catalog.version()).isEqualTo(9);
    assertThat(catalog.attractions()).extracting(CatalogAttraction::name).containsExactly("New");
    verify(cache)
        .put(
            org.mockito.ArgumentMatchers.<Map<Language, Catalog>>argThat(
                m -> m.keySet().containsAll(List.of(Language.RO, Language.EN))));
  }

  @Test
  void whenTheAdminBackendIsDownTheLastCopyIsServed() {
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(admin.getAttractions(null)).thenThrow(new ResourceAccessException("connection refused"));

    assertThat(service.get(Language.RO)).isSameAs(last);

    verify(cache, never()).put(any());
  }

  @Test
  void whenTheAdminBackendAnswersWithAnErrorTheLastCopyIsServedToo() {
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(admin.getAttractions(null))
        .thenThrow(
            org.springframework.web.client.HttpServerErrorException.create(
                org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                "error",
                org.springframework.http.HttpHeaders.EMPTY,
                new byte[0],
                null));

    assertThat(service.get(Language.RO)).isSameAs(last);
  }

  @Test
  void withNothingCachedAndTheAdminBackendDownTheRequestFails() {
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.empty());
    when(admin.getAttractions(null)).thenThrow(new ResourceAccessException("connection refused"));

    assertThatThrownBy(() -> service.get(Language.RO))
        .isInstanceOf(CatalogUnavailableException.class);
  }

  @Test
  void afterAFailureTheAdminBackendIsNotAskedAgainDuringTheBackoff() {
    AttractionCatalogService backingOff =
        new AttractionCatalogService(admin, cache, Duration.ofMinutes(1));
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(admin.getAttractions(null)).thenThrow(new ResourceAccessException("down"));

    backingOff.get(Language.RO);
    backingOff.get(Language.RO);
    backingOff.get(Language.RO);

    verify(admin, times(1)).getAttractions(null);
  }

  @Test
  void evictDropsTheFreshCopyAndForgetsAFailedCall() {
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(admin.getAttractions(null)).thenThrow(new ResourceAccessException("down"));
    AttractionCatalogService backingOff =
        new AttractionCatalogService(admin, cache, Duration.ofMinutes(5));
    backingOff.get(Language.RO);

    backingOff.evict();
    org.mockito.Mockito.reset(admin);
    when(admin.getAttractions(null)).thenReturn(adminAnswer());

    assertThat(backingOff.get(Language.RO).version()).isEqualTo(9);
    verify(cache).evictFresh();
  }

  @Test
  void expireDropsTheFreshCopyButKeepsTheBackoffSoADownAdminBackendIsNotHammered() {
    when(cache.fresh(Language.RO)).thenReturn(Optional.empty());
    when(cache.last(Language.RO)).thenReturn(Optional.of(last));
    when(admin.getAttractions(null)).thenThrow(new ResourceAccessException("down"));
    AttractionCatalogService backingOff =
        new AttractionCatalogService(admin, cache, Duration.ofMinutes(5));
    backingOff.get(Language.RO);

    backingOff.expire();
    backingOff.expire();

    assertThat(backingOff.get(Language.RO)).isSameAs(last);
    verify(admin, times(1)).getAttractions(null);
    verify(cache, times(2)).evictFresh();
  }
}
