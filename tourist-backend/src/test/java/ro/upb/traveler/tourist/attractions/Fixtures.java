package ro.upb.traveler.tourist.attractions;

import java.util.List;
import java.util.UUID;
import ro.upb.traveler.tourist.adminclient.model.AttractionChanges;
import ro.upb.traveler.tourist.adminclient.model.GeoPoint;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalAttractionTranslation;
import ro.upb.traveler.tourist.adminclient.model.InternalAttractionTranslations;

/** Answers of the admin backend for the tests. */
final class Fixtures {

  static final double PELES_LAT = 45.3599;
  static final double PELES_LON = 25.5427;
  static final double MONASTERY_LAT = 45.3540;
  static final double MONASTERY_LON = 25.5480;

  private Fixtures() {}

  static InternalAttraction attraction(
      UUID id,
      InternalAttraction.StatusEnum status,
      double lat,
      double lon,
      String nameRo,
      String nameEn,
      String photoKey) {
    return new InternalAttraction()
        .id(id)
        .status(status)
        .location(new GeoPoint().lat(lat).lon(lon))
        .pointValue(10)
        .visitMinutes(15)
        .dangerRadiusM(100)
        .dangerFlag(false)
        .dangerMessage(null)
        .qrVersion(1)
        .photoKey(photoKey)
        .version(5L)
        .translations(
            new InternalAttractionTranslations()
                .ro(
                    new InternalAttractionTranslation()
                        .name(nameRo)
                        .description("Descriere " + nameRo)
                        .history(null))
                .en(
                    new InternalAttractionTranslation()
                        .name(nameEn)
                        .description("About " + nameEn)
                        .history("History of " + nameEn)));
  }

  static InternalAttraction open(UUID id, double lat, double lon, String nameRo, String nameEn) {
    return attraction(id, InternalAttraction.StatusEnum.OPEN, lat, lon, nameRo, nameEn, null);
  }

  static AttractionChanges changes(long version, InternalAttraction... attractions) {
    return new AttractionChanges().version(version).attractions(List.of(attractions));
  }

  static CatalogAttraction catalogAttraction(UUID id, String status, String name) {
    return new CatalogAttraction(
        id, status, PELES_LAT, PELES_LON, 10, 15, false, null, 100, 1, null, name, "d", null);
  }
}
