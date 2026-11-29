package ro.upb.traveler.tourist.attractions;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import ro.upb.traveler.tourist.adminclient.model.AttractionChanges;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalAttractionTranslation;

/** Turns the answer of the admin backend into one catalogue per language. */
final class CatalogMapper {

  private CatalogMapper() {}

  /** Both languages; removed attractions are dropped, closed ones stay with their status. */
  static Map<Language, Catalog> localise(AttractionChanges changes) {
    Map<Language, List<CatalogAttraction>> byLanguage = new EnumMap<>(Language.class);
    for (Language language : Language.values()) {
      byLanguage.put(language, new ArrayList<>());
    }
    for (InternalAttraction attraction : changes.getAttractions()) {
      if (attraction.getStatus() == InternalAttraction.StatusEnum.REMOVED) {
        continue;
      }
      byLanguage.get(Language.RO).add(map(attraction, attraction.getTranslations().getRo()));
      byLanguage.get(Language.EN).add(map(attraction, attraction.getTranslations().getEn()));
    }
    Map<Language, Catalog> result = new EnumMap<>(Language.class);
    byLanguage.forEach((language, list) ->
        result.put(language, new Catalog(changes.getVersion(), List.copyOf(list))));
    return result;
  }

  private static CatalogAttraction map(
      InternalAttraction a, InternalAttractionTranslation translation) {
    return new CatalogAttraction(
        a.getId(),
        a.getStatus().getValue(),
        a.getLocation().getLat(),
        a.getLocation().getLon(),
        a.getPointValue(),
        a.getVisitMinutes(),
        a.getDangerFlag(),
        a.getDangerMessage(),
        a.getDangerRadiusM(),
        a.getQrVersion(),
        a.getPhotoKey(),
        translation.getName(),
        translation.getDescription(),
        translation.getHistory());
  }
}
