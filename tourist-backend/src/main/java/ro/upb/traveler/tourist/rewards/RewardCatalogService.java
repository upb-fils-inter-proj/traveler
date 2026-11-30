package ro.upb.traveler.tourist.rewards;

import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.RewardChanges;

/**
 * The rewards of the marketplace, with the same rules as the attraction catalogue: a copy younger
 * than 60 seconds is served from Redis; otherwise every reward is fetched from the admin backend
 * ({@code GET /internal/v1/rewards} without {@code since}: a full copy needs no merging) and
 * cached. When the admin backend fails, the last copy ever received is served and a warning is
 * logged; only when there is none the request fails ({@link RewardsUnavailableException}). After a
 * failure the admin backend is not asked again for a few seconds.
 */
@Service
class RewardCatalogService {

  private static final Logger log = LoggerFactory.getLogger(RewardCatalogService.class);

  private final InternalApi admin;
  private final RewardCache cache;
  private final Duration retryBackoff;
  private volatile long retryAfterNanos;
  private volatile boolean backingOff;

  RewardCatalogService(
      InternalApi admin,
      RewardCache cache,
      @Value("${traveler.rewards.retry-backoff:10s}") Duration retryBackoff) {
    this.admin = admin;
    this.cache = cache;
    this.retryBackoff = retryBackoff;
  }

  RewardCatalog get() {
    Optional<RewardCatalog> fresh = cache.fresh();
    if (fresh.isPresent()) {
      return fresh.get();
    }
    if (backingOff && System.nanoTime() - retryAfterNanos < 0) {
      return fallback(null);
    }
    try {
      RewardChanges changes = admin.getRewards(null);
      RewardCatalog catalog = RewardMapper.toCatalog(changes);
      cache.put(catalog);
      backingOff = false;
      return catalog;
    } catch (RuntimeException e) {
      retryAfterNanos = System.nanoTime() + retryBackoff.toNanos();
      backingOff = !retryBackoff.isZero();
      return fallback(e);
    }
  }

  private RewardCatalog fallback(RuntimeException failure) {
    Optional<RewardCatalog> last = cache.last();
    if (last.isPresent()) {
      if (failure != null) {
        log.warn(
            "The admin backend is not available, serving the last known rewards (version {}): {}",
            last.get().version(),
            failure.toString());
      }
      return last.get();
    }
    if (failure != null) {
      log.warn(
          "The admin backend is not available and no rewards are cached: {}", failure.toString());
    }
    throw new RewardsUnavailableException(failure);
  }
}
