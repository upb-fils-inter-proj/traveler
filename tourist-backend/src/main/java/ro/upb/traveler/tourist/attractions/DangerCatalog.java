package ro.upb.traveler.tourist.attractions;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The part of the catalogue the danger flow needs, for code outside this package (US-09). It can
 * drop the cached copy at once and patch it, so the next {@code GET /attractions} shows the flag
 * whatever the admin backend answers.
 */
@Component
public class DangerCatalog {

  /**
   * An attraction with its danger state and the data of the alert (both names, the location).
   *
   * @param message the warning; null or empty when not flagged
   */
  public record State(
      UUID attractionId,
      String nameRo,
      String nameEn,
      double lat,
      double lon,
      boolean flagged,
      String message,
      int radiusM) {}

  private final AttractionCatalogService catalogs;
  private final CatalogCache cache;

  DangerCatalog(AttractionCatalogService catalogs, CatalogCache cache) {
    this.catalogs = catalogs;
    this.cache = cache;
  }

  /**
   * Evicts the cached catalogue (the last copy stays as the fallback), reads it again from the
   * admin backend and makes sure the attraction has the state that was asked for: the admin backend
   * already stored it, but when it is slow or down the old copy is served, so that copy is patched
   * and cached again. Empty when the attraction is not in the catalogue (unknown or removed).
   *
   * @throws CatalogUnavailableException when there is no catalogue at all
   */
  public Optional<State> refresh(UUID id, boolean flagged, String message, Integer radiusM) {
    catalogs.evict();
    Catalog ro = catalogs.get(Language.RO);
    Optional<CatalogAttraction> found = find(ro, id);
    if (found.isEmpty()) {
      return Optional.empty();
    }
    CatalogAttraction current = found.get();
    String wantedMessage = flagged ? message : null;
    int wantedRadius = radiusM == null ? current.dangerRadiusM() : radiusM;
    boolean stale =
        current.dangerFlag() != flagged
            || (flagged
                && (!java.util.Objects.equals(current.dangerMessage(), wantedMessage)
                    || current.dangerRadiusM() != wantedRadius));
    if (stale) {
      patch(id, flagged, wantedMessage, wantedRadius);
    }
    Catalog en = catalogs.get(Language.EN);
    String nameEn = find(en, id).map(CatalogAttraction::name).orElse(current.name());
    return Optional.of(
        new State(
            id,
            current.name(),
            nameEn,
            current.lat(),
            current.lon(),
            flagged,
            wantedMessage,
            wantedRadius));
  }

  /**
   * Like {@link #states()}, but the cached copy is dropped first, so the answer is never older than
   * the last call to the admin backend. After a failed call the admin backend is not asked again
   * until the back-off (10 s) has passed, and the last known copy is used meanwhile.
   *
   * @throws CatalogUnavailableException when there is no catalogue at all
   */
  public List<State> freshStates() {
    catalogs.expire();
    return states();
  }

  /** Every attraction of the cached catalogue with its state (the catalogue is read as usual). */
  public List<State> states() {
    Catalog ro = catalogs.get(Language.RO);
    Catalog en = catalogs.get(Language.EN);
    Map<UUID, String> namesEn = new java.util.HashMap<>();
    en.attractions().forEach(a -> namesEn.put(a.id(), a.name()));
    List<State> states = new ArrayList<>();
    for (CatalogAttraction a : ro.attractions()) {
      states.add(
          new State(
              a.id(),
              a.name(),
              namesEn.getOrDefault(a.id(), a.name()),
              a.lat(),
              a.lon(),
              a.dangerFlag(),
              a.dangerMessage(),
              a.dangerRadiusM()));
    }
    return states;
  }

  private void patch(UUID id, boolean flagged, String message, int radiusM) {
    Map<Language, Catalog> patched = new EnumMap<>(Language.class);
    for (Language language : Language.values()) {
      Catalog catalog = catalogs.get(language);
      List<CatalogAttraction> list = new ArrayList<>();
      for (CatalogAttraction a : catalog.attractions()) {
        list.add(
            a.id().equals(id)
                ? new CatalogAttraction(
                    a.id(),
                    a.status(),
                    a.lat(),
                    a.lon(),
                    a.pointValue(),
                    a.visitMinutes(),
                    flagged,
                    message,
                    radiusM,
                    a.qrVersion(),
                    a.photoKey(),
                    a.name(),
                    a.description(),
                    a.history())
                : a);
      }
      patched.put(language, new Catalog(catalog.version(), patchTag(list), List.copyOf(list)));
    }
    cache.put(patched);
  }

  /**
   * A tag from 1 to {@link Catalog#MAX_PATCH_TAG} derived from the danger state of every attraction
   * (CRC-32 of a canonical text, so it is the same on every node and after a restart). It is never
   * 0, so a patched copy always differs from the unpatched one, and it changes when the flag is
   * set, changed or cleared.
   */
  static long patchTag(List<CatalogAttraction> attractions) {
    StringBuilder text = new StringBuilder();
    attractions.stream()
        .sorted(java.util.Comparator.comparing(CatalogAttraction::id))
        .forEach(a ->
            text.append(a.id())
                .append('|')
                .append(a.dangerFlag())
                .append('|')
                .append(a.dangerMessage() == null ? "" : a.dangerMessage())
                .append('|')
                .append(a.dangerRadiusM())
                .append('\n'));
    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
    crc.update(text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    return 1 + crc.getValue() % Catalog.MAX_PATCH_TAG;
  }

  private static Optional<CatalogAttraction> find(Catalog catalog, UUID id) {
    return catalog.attractions().stream().filter(a -> a.id().equals(id)).findFirst();
  }
}
