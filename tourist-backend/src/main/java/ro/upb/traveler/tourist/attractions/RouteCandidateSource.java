package ro.upb.traveler.tourist.attractions;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * What the route generator needs from the attraction side: the cached catalogue and the claims of
 * the user. The catalogue types stay package-private; routes only see {@link RouteCandidate}.
 */
@Component
public class RouteCandidateSource {

  private final AttractionCatalogService catalogs;
  private final ClaimRepository claims;

  RouteCandidateSource(AttractionCatalogService catalogs, ClaimRepository claims) {
    this.catalogs = catalogs;
    this.claims = claims;
  }

  /**
   * The open, non-dangerous attractions the user has not claimed: one query for the claimed ids,
   * the catalogue from the cache.
   *
   * @throws InvalidRequestException when {@code lang} is not ro or en
   * @throws CatalogUnavailableException when no copy of the catalogue exists
   */
  public List<RouteCandidate> candidates(UUID userId, String lang) {
    Language language = Language.parse(lang);
    Set<UUID> claimed = claims.claimedAttractionIds(userId);
    return catalogs.get(language).attractions().stream()
        .filter(a -> a.isOpen() && !a.dangerFlag() && !claimed.contains(a.id()))
        .map(a ->
            new RouteCandidate(
                a.id(), a.name(), a.lat(), a.lon(), a.pointValue(), a.visitMinutes()))
        .toList();
  }
}
