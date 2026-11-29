package ro.upb.traveler.tourist.danger;

import java.util.Optional;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.attractions.CatalogUnavailableException;
import ro.upb.traveler.tourist.attractions.DangerCatalog;

/**
 * The safety net for a flag the admin backend could not deliver (propagation {@code pending}):
 * every 30 seconds the catalogue (read as usual, at most once a minute from the admin backend) is
 * compared with the stored alerts, and every attraction whose danger state differs is applied the
 * same way as by the internal call. So a missed call is caught within about a minute, with the
 * points and the pushes.
 */
@Component
public class DangerReconciler {

  private static final Logger log = LoggerFactory.getLogger(DangerReconciler.class);

  private final DangerCatalog catalog;
  private final DangerRecorder recorder;
  private final DangerService service;

  DangerReconciler(DangerCatalog catalog, DangerRecorder recorder, DangerService service) {
    this.catalog = catalog;
    this.recorder = recorder;
    this.service = service;
  }

  @Scheduled(
      fixedDelayString = "${traveler.danger.reconcile-interval:30s}",
      initialDelayString = "${traveler.danger.reconcile-interval:30s}")
  @SchedulerLock(name = "danger-reconciler", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
  public void reconcile() {
    try {
      for (DangerCatalog.State state : catalog.states()) {
        Optional<DangerRecorder.Stored> stored = recorder.stored(state.attractionId());
        if (differs(state, stored)) {
          log.info(
              "Attraction {} is {} in the catalogue: applying it",
              state.attractionId(),
              state.flagged() ? "flagged" : "not flagged");
          service.apply(state);
        }
      }
    } catch (CatalogUnavailableException e) {
      log.debug("No catalogue to reconcile the danger flags with");
    } catch (RuntimeException e) {
      log.warn("Reconciling the danger flags failed: {}", e.toString());
    }
  }

  static boolean differs(DangerCatalog.State state, Optional<DangerRecorder.Stored> stored) {
    if (state.flagged()) {
      return stored.isEmpty()
          || !stored.get().active()
          || !java.util.Objects.equals(
              stored.get().message(), state.message() == null ? "" : state.message())
          || stored.get().radiusM() != state.radiusM();
    }
    return stored.isPresent() && stored.get().active();
  }
}
