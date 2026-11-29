package ro.upb.traveler.tourist.attractions;

import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.features.Dependency;
import ro.upb.traveler.tourist.features.DependencyProbe;

/** Checks the object storage (through its circuit breaker). */
@Component
class StorageProbe implements DependencyProbe {

  private final PhotoStorage storage;

  StorageProbe(PhotoStorage storage) {
    this.storage = storage;
  }

  @Override
  public Dependency dependency() {
    return Dependency.OBJECT_STORAGE;
  }

  @Override
  public void check() {
    storage.ping();
  }
}
