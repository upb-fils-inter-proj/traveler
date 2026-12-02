package ro.upb.traveler.tourist.attractions;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Builds the answers of the attraction endpoints. */
@Service
class AttractionService {

  /**
   * Versions are catalogue version * 1,000,000,000 + patch tag * 10,000 + number of claims. An
   * account has far fewer than 10,000 claims (the catalogue has 10 to 100 attractions) and the tag
   * stays below 100,000, so the three parts never mix.
   */
  static final long CLAIMS_RANGE = 1_000_000_000L;

  static final long TAG_UNIT = 10_000L;

  static final int DEFAULT_RADIUS_M = 50;
  static final int MAX_RADIUS_M = 1000;

  private final AttractionCatalogService catalogs;
  private final ClaimRepository claims;
  private final DistanceRepository distances;

  AttractionService(
      AttractionCatalogService catalogs, ClaimRepository claims, DistanceRepository distances) {
    this.catalogs = catalogs;
    this.claims = claims;
    this.distances = distances;
  }

  /**
   * The catalogue for a tourist, or empty when the app already has it (HTTP 304).
   *
   * <p>The version the app stores is the catalogue version combined with the number of claims of
   * the tourist, because the {@code claimed} flag is part of the answer: a claim made on another
   * device changes the version although the catalogue did not. A catalogue patched with a danger
   * flag carries a tag too, so a phone that holds the pre-flag version gets the flag at once. Both
   * numbers only ever grow, so the combined number changes whenever one of them does. A position is
   * never part of the version, so when one is sent the answer is always complete (distances change
   * with every step).
   */
  Optional<CatalogDto> list(
      UUID userId, Language language, Long knownVersion, Coordinates position) {
    Catalog catalog = catalogs.get(language);
    Set<UUID> claimed = claims.claimedAttractionIds(userId);
    long version = combine(catalog.version(), catalog.patchTag(), claimed.size());
    if (position == null && knownVersion != null && knownVersion == version) {
      return Optional.empty();
    }
    Map<UUID, Double> distance =
        position == null ? Map.of() : distances.distances(position, catalog.attractions());
    List<AttractionDto> list =
        catalog.attractions().stream()
            .map(a -> toDto(a, claimed.contains(a.id()), distance.get(a.id())))
            .sorted(
                position == null
                    ? Comparator.comparing(AttractionDto::name)
                    : Comparator.comparing(AttractionDto::distanceM)
                        .thenComparing(AttractionDto::id))
            .toList();
    return Optional.of(new CatalogDto(version, list));
  }

  /**
   * The unclaimed, open attractions within {@code radiusM} meters, nearest first. An attraction
   * flagged as dangerous is left out too, because a check-in there is refused.
   */
  NearbyDto nearby(UUID userId, Language language, Coordinates position, Integer radiusM) {
    int radius = radiusM == null ? DEFAULT_RADIUS_M : radiusM;
    if (radius < 1 || radius > MAX_RADIUS_M) {
      throw new InvalidRequestException("radiusM must be between 1 and " + MAX_RADIUS_M);
    }
    Set<UUID> claimed = claims.claimedAttractionIds(userId);
    List<CatalogAttraction> candidates =
        catalogs.get(language).attractions().stream()
            .filter(a -> a.isOpen() && !a.dangerFlag() && !claimed.contains(a.id()))
            .toList();
    Map<UUID, Double> distance = distances.distances(position, candidates);
    List<AttractionDto> list =
        candidates.stream()
            .filter(a -> distance.get(a.id()) <= radius)
            .map(a -> toDto(a, false, distance.get(a.id())))
            .sorted(Comparator.comparing(AttractionDto::distanceM).thenComparing(AttractionDto::id))
            .toList();
    return new NearbyDto(radius, list);
  }

  /** The photo key of an attraction of the catalogue, if it has a photo. */
  Optional<String> photoKey(UUID attractionId) {
    return catalogs.get(Language.RO).attractions().stream()
        .filter(a -> a.id().equals(attractionId))
        .map(CatalogAttraction::photoKey)
        .filter(key -> key != null && !key.isBlank())
        .findFirst();
  }

  static long combine(long catalogVersion, int claimCount) {
    return combine(catalogVersion, 0, claimCount);
  }

  static long combine(long catalogVersion, long patchTag, int claimCount) {
    return catalogVersion * CLAIMS_RANGE + patchTag * TAG_UNIT + claimCount;
  }

  static AttractionDto toDto(CatalogAttraction a, boolean claimed, Double distanceM) {
    return new AttractionDto(
        a.id(),
        a.status(),
        new AttractionDto.Location(a.lat(), a.lon()),
        a.pointValue(),
        a.visitMinutes(),
        a.dangerFlag(),
        a.dangerMessage(),
        a.dangerRadiusM(),
        a.name(),
        a.description(),
        a.history(),
        photoUrl(a),
        claimed,
        distanceM == null ? null : Math.round(distanceM * 10) / 10.0);
  }

  /**
   * The photo endpoint with a short tag of the photo key: a replaced photo has a new URL, so the
   * app does not keep showing the old one for the 24 hours of the photo's Cache-Control.
   */
  private static String photoUrl(CatalogAttraction a) {
    if (a.photoKey() == null || a.photoKey().isBlank()) {
      return null;
    }
    return "/attractions/" + a.id() + "/photo?v=" + PhotoTags.of(a.photoKey());
  }
}
