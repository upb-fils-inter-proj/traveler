package ro.upb.traveler.tourist.danger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import ro.upb.traveler.tourist.attractions.DangerCatalog;

class DangerServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

  private final DangerCatalog catalog = mock(DangerCatalog.class);
  private final DangerRecorder recorder = mock(DangerRecorder.class);
  private final DangerNotifier notifier = mock(DangerNotifier.class);
  private final DangerService service =
      new DangerService(catalog, recorder, notifier, Clock.fixed(NOW, ZoneOffset.UTC));

  private final UUID id = UUID.randomUUID();

  private DangerCatalog.State state(boolean flagged) {
    return new DangerCatalog.State(
        id, "Peleș", "Peles", 45.36, 25.54, flagged, flagged ? "Drum închis" : null, 150);
  }

  @Test
  void flaggingRefreshesTheCatalogueThenAwardsThenNotifies() {
    DangerCatalog.State state = state(true);
    List<Award> awards =
        List.of(new Award(UUID.randomUUID(), 10), new Award(UUID.randomUUID(), 25));
    when(catalog.refresh(id, true, "Drum închis", 150)).thenReturn(Optional.of(state));
    when(recorder.flag(state, NOW)).thenReturn(awards);

    DangerResult result = service.apply(id, true, "Drum închis", 150);

    assertThat(result).isEqualTo(new DangerResult(2, 35));
    InOrder order = inOrder(catalog, recorder, notifier);
    order.verify(catalog).refresh(id, true, "Drum închis", 150);
    order.verify(recorder).flag(state, NOW);
    order.verify(notifier).notifyAll(awards, state);
  }

  @Test
  void aRepeatedFlagAwardsNothingAndNotifiesNobody() {
    DangerCatalog.State state = state(true);
    when(catalog.refresh(id, true, "Drum închis", 150)).thenReturn(Optional.of(state));
    when(recorder.flag(state, NOW)).thenReturn(List.of());

    assertThat(service.apply(id, true, "Drum închis", 150)).isEqualTo(new DangerResult(0, 0));
  }

  @Test
  void clearingTheFlagTakesNothingBackAndSendsNoPush() {
    DangerCatalog.State state = state(false);
    when(catalog.refresh(id, false, null, null)).thenReturn(Optional.of(state));

    assertThat(service.apply(id, false, null, null)).isEqualTo(new DangerResult(0, 0));

    verify(recorder).clear(id, NOW);
    verify(recorder, never()).flag(any(), any());
    verify(notifier, never()).notifyAll(any(), any());
  }

  @Test
  void anAttractionThatIsNotInTheCatalogueIsNotFound() {
    when(catalog.refresh(id, true, "x", null)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.apply(id, true, "x", null))
        .isInstanceOf(AttractionNotFoundException.class);

    verify(recorder, never()).flag(any(), any());
  }
}
