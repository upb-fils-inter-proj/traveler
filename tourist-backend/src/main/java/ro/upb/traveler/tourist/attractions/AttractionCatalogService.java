package ro.upb.traveler.tourist.attractions;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.AttractionChanges;

/**
 * The attraction catalogue. A copy younger than 60 seconds is served from Redis. Otherwise the
 * whole catalogue is fetched from the admin backend (no {@code since}: with 10 to 100 attractions
 * the answer is small, and a full copy needs no merging) and cached for every language. When the
 * admin backend fails, the last copy ever received is served and a warning is logged; only when
 * there is none the request fails ({@link CatalogUnavailableException}).
 *
 * <p>After a failure the admin backend is not asked again for a few seconds, so that requests are
 * not all delayed by its timeout while it is down.
 */
@Service
class AttractionCatalogService {

  private static final Logger log = LoggerFactory.getLogger(AttractionCatalogService.class);

  private final InternalApi admin;
  private final CatalogCache cache;
  private final Duration retryBackoff;
  private volatile long retryAfterNanos;
  private volatile boolean backingOff;

  AttractionCatalogService(
      InternalApi admin,
      CatalogCache cache,
      @Value("${traveler.attractions.retry-backoff:10s}") Duration retryBackoff) {
    this.admin = admin;
    this.cache = cache;
    this.retryBackoff = retryBackoff;
  }

  Catalog get(Language language) {
    Optional<Catalog> fresh = cache.fresh(language);
    if (fresh.isPresent()) {
      return fresh.get();
    }
    if (backingOff && System.nanoTime() - retryAfterNanos < 0) {
      return fallback(language, null);
    }
    try {
      AttractionChanges changes = admin.getAttractions(null);
      Map<Language, Catalog> catalogs = CatalogMapper.localise(changes);
      cache.put(catalogs);
      backingOff = false;
      return catalogs.get(language);
    } catch (RuntimeException e) {
      retryAfterNanos = System.nanoTime() + retryBackoff.toNanos();
      backingOff = !retryBackoff.isZero();
      return fallback(language, e);
    }
  }

  /**
   * Drops the fresh copy and forgets a failed call, so the next {@link #get} asks the admin backend
   * at once. Used when the danger flag changes (US-09).
   */
  void evict() {
    cache.evictFresh();
    backingOff = false;
  }

  /**
   * Drops the fresh copy but keeps the back-off after a failure: the next {@link #get} asks the
   * admin backend unless it failed less than the back-off ago, in which case the last copy is
   * served. Used by the danger reconciler (US-09), which runs every few seconds and must not hammer
   * an admin backend that is down.
   */
  void expire() {
    cache.evictFresh();
  }

  private Catalog fallback(Language language, RuntimeException failure) {
    Optional<Catalog> last = cache.last(language);
    if (last.isPresent()) {
      if (failure != null) {
        log.warn(
            "The admin backend is not available, serving the last known attractions (version {}): {}",
            last.get().version(),
            failure.toString());
      }
      return last.get();
    }
    if (failure != null) {
      log.warn(
          "The admin backend is not available and no attractions are cached: {}",
          failure.toString());
    }
    throw new CatalogUnavailableException(failure);
  }
}
