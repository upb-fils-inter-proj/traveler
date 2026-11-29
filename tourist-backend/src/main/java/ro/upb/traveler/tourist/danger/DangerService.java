package ro.upb.traveler.tourist.danger;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.attractions.DangerCatalog;

/**
 * The danger flow of spec 4.2, called by the admin backend (internal API) and by {@link
 * DangerReconciler}: refreshes the cached catalogue at once, then runs the transaction ({@link
 * DangerRecorder}), then sends the pushes. Nothing here is transactional itself, so the pushes
 * leave only after the commit.
 */
@Service
public class DangerService {

  private static final Logger log = LoggerFactory.getLogger(DangerService.class);

  private final DangerCatalog catalog;
  private final DangerRecorder recorder;
  private final DangerNotifier notifier;
  private final Clock clock;

  DangerService(
      DangerCatalog catalog, DangerRecorder recorder, DangerNotifier notifier, Clock clock) {
    this.catalog = catalog;
    this.recorder = recorder;
    this.notifier = notifier;
    this.clock = clock;
  }

  /**
   * Sets or clears the flag. Idempotent: the same state twice awards nothing twice, and clearing
   * takes no points back.
   *
   * @param message required when {@code flagged}
   * @param radiusM null keeps the radius of the attraction
   * @throws AttractionNotFoundException when the attraction is not in the catalogue
   */
  public DangerResult apply(UUID attractionId, boolean flagged, String message, Integer radiusM) {
    DangerCatalog.State state =
        catalog
            .refresh(attractionId, flagged, message, radiusM)
            .orElseThrow(AttractionNotFoundException::new);
    return apply(state);
  }

  DangerResult apply(DangerCatalog.State state) {
    if (!state.flagged()) {
      recorder.clear(state.attractionId(), clock.instant());
      return DangerResult.NONE;
    }
    List<Award> awards = recorder.flag(state, clock.instant());
    log.info(
        "Danger flag of attraction {}: {} tourists got points",
        state.attractionId(),
        awards.size());
    notifier.notifyAll(awards, state);
    return new DangerResult(awards.size(), awards.stream().mapToInt(Award::points).sum());
  }
}
