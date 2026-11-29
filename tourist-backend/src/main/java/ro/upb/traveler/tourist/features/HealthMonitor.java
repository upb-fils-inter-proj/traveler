package ro.upb.traveler.tourist.features;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every 5 seconds checks the dependencies and switches the feature flags of the ones that fail
 * (NFR-06, AC-39): see {@link Dependency} for which dependency switches which feature. The flags go
 * back on by themselves once the dependency works again.
 *
 * <p>A dependency is down when its probe fails or its circuit breaker is open. A half-open breaker
 * counts as up: the next calls are the trial, and the next run turns the flag off again if they
 * fail. The probes run side by side, so a run takes as long as the slowest one (a few seconds at
 * most, because every call has a timeout). ShedLock lets one instance run it at a time; the flags
 * are shared through the database. A flag set by hand ({@code manual:} reason) is never changed.
 */
@Component
public class HealthMonitor {

  private static final Logger log = LoggerFactory.getLogger(HealthMonitor.class);

  private final List<DependencyProbe> probes;
  private final CircuitBreakerRegistry breakers;
  private final FeatureFlagService flags;
  private final Map<Dependency, Boolean> wasDown = new EnumMap<>(Dependency.class);

  HealthMonitor(
      List<DependencyProbe> probes, CircuitBreakerRegistry breakers, FeatureFlagService flags) {
    this.probes = probes;
    this.breakers = breakers;
    this.flags = flags;
  }

  @Scheduled(fixedDelayString = "${traveler.health.interval:5s}")
  @SchedulerLock(name = "health-monitor", lockAtMostFor = "PT30S", lockAtLeastFor = "PT3S")
  public void scheduled() {
    try {
      run();
    } catch (RuntimeException e) {
      log.warn("The health monitor could not update the feature flags: {}", e.toString());
    }
  }

  /** One run. Returns the dependencies that are down. */
  public synchronized Set<Dependency> run() {
    Set<Dependency> down = EnumSet.noneOf(Dependency.class);
    for (Dependency dependency : Dependency.values()) {
      if (dependency != Dependency.DATABASE && breakerIsOpen(dependency)) {
        down.add(dependency);
      }
    }
    down.addAll(failedProbes());
    logChanges(down);

    Map<Feature, String> disabled = new LinkedHashMap<>();
    for (Dependency dependency : down) {
      for (Feature feature : dependency.disables()) {
        disabled.merge(feature, "unavailable: " + dependency.label(), (a, b) -> a + ", " + b);
      }
    }
    List<String> changed = flags.applyAutomatic(disabled);
    if (!changed.isEmpty()) {
      log.warn("Feature flags changed: {} (down: {})", changed, down);
    }
    return down;
  }

  private boolean breakerIsOpen(Dependency dependency) {
    if (dependency.breaker() == null) {
      return false;
    }
    return breakers
        .find(dependency.breaker())
        .map(CircuitBreaker::getState)
        .filter(state ->
            state == CircuitBreaker.State.OPEN || state == CircuitBreaker.State.FORCED_OPEN)
        .isPresent();
  }

  private Set<Dependency> failedProbes() {
    Set<Dependency> failed = EnumSet.noneOf(Dependency.class);
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      Map<DependencyProbe, Future<?>> running = new LinkedHashMap<>();
      for (DependencyProbe probe : probes) {
        running.put(
            probe,
            executor.submit(() -> {
              probe.check();
              return null;
            }));
      }
      for (Map.Entry<DependencyProbe, Future<?>> entry : running.entrySet()) {
        try {
          entry.getValue().get();
        } catch (ExecutionException e) {
          log.debug("{} check failed: {}", entry.getKey().dependency().label(), e.getCause());
          failed.add(entry.getKey().dependency());
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          failed.add(entry.getKey().dependency());
        }
      }
    }
    return failed;
  }

  private void logChanges(Set<Dependency> down) {
    for (Dependency dependency : Dependency.values()) {
      boolean now = down.contains(dependency);
      Boolean before = wasDown.put(dependency, now);
      if (before != null && before != now) {
        if (now) {
          log.warn("{} is down", dependency.label());
        } else {
          log.info("{} is back", dependency.label());
        }
      }
    }
  }
}
