package ro.upb.traveler.tourist.danger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.attractions.CatalogUnavailableException;
import ro.upb.traveler.tourist.attractions.DangerCatalog;

class DangerReconcilerTest {

  private final DangerCatalog catalog = mock(DangerCatalog.class);
  private final DangerRecorder recorder = mock(DangerRecorder.class);
  private final DangerService service = mock(DangerService.class);
  private final DangerReconciler reconciler = new DangerReconciler(catalog, recorder, service);

  private static DangerCatalog.State state(UUID id, boolean flagged, String message, int radius) {
    return new DangerCatalog.State(id, "Alfa", "Alpha", 45.0, 25.0, flagged, message, radius);
  }

  @Test
  void aFlagTheTouristBackendNeverSawIsApplied() {
    UUID id = UUID.randomUUID();
    DangerCatalog.State flagged = state(id, true, "Pericol", 100);
    when(catalog.freshStates()).thenReturn(List.of(flagged));
    when(recorder.stored(id)).thenReturn(Optional.empty());

    reconciler.reconcile();

    verify(service).apply(flagged);
  }

  @Test
  void aFlagThatIsAlreadyStoredIsLeftAlone() {
    UUID id = UUID.randomUUID();
    when(catalog.freshStates()).thenReturn(List.of(state(id, true, "Pericol", 100)));
    when(recorder.stored(id))
        .thenReturn(Optional.of(new DangerRecorder.Stored(true, "Pericol", 100)));

    reconciler.reconcile();

    verify(service, never()).apply(any(DangerCatalog.State.class));
  }

  @Test
  void aChangedMessageOrRadiusIsApplied() {
    UUID id = UUID.randomUUID();
    assertThat(
            DangerReconciler.differs(
                state(id, true, "Nou", 100),
                Optional.of(new DangerRecorder.Stored(true, "Vechi", 100))))
        .isTrue();
    assertThat(
            DangerReconciler.differs(
                state(id, true, "Pericol", 200),
                Optional.of(new DangerRecorder.Stored(true, "Pericol", 100))))
        .isTrue();
  }

  @Test
  void aFlagThatWasClearedAndSetAgainIsApplied() {
    UUID id = UUID.randomUUID();
    assertThat(
            DangerReconciler.differs(
                state(id, true, "Pericol", 100),
                Optional.of(new DangerRecorder.Stored(false, "Pericol", 100))))
        .isTrue();
  }

  @Test
  void aFlagClearedInTheCatalogueIsClearedHere() {
    UUID id = UUID.randomUUID();
    assertThat(
            DangerReconciler.differs(
                state(id, false, null, 100),
                Optional.of(new DangerRecorder.Stored(true, "Pericol", 100))))
        .isTrue();
    assertThat(DangerReconciler.differs(state(id, false, null, 100), Optional.empty())).isFalse();
    assertThat(
            DangerReconciler.differs(
                state(id, false, null, 100),
                Optional.of(new DangerRecorder.Stored(false, "Pericol", 100))))
        .isFalse();
  }

  @Test
  void noCatalogueAndFailuresDoNotEscape() {
    when(catalog.freshStates()).thenThrow(new CatalogUnavailableException(null));
    reconciler.reconcile();

    org.mockito.Mockito.doThrow(new IllegalStateException("boom")).when(catalog).freshStates();
    reconciler.reconcile();

    verify(service, never()).apply(any(DangerCatalog.State.class));
  }

  @Test
  void readsTheCatalogueFreshNotThroughTheCache() {
    when(catalog.freshStates()).thenReturn(List.of());

    reconciler.reconcile();

    verify(catalog).freshStates();
    verify(catalog, never()).states();
  }
}
