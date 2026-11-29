package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction.StatusEnum;

class CatalogMapperTest {

  private final UUID peles = UUID.randomUUID();
  private final UUID closed = UUID.randomUUID();
  private final UUID removed = UUID.randomUUID();

  private Map<Language, Catalog> localise() {
    InternalAttraction withPhoto =
        Fixtures.attraction(
            peles,
            StatusEnum.OPEN,
            Fixtures.PELES_LAT,
            Fixtures.PELES_LON,
            "Castelul Peleș",
            "Peleș Castle",
            "attractions/" + peles + "/a.webp");
    withPhoto.setDangerFlag(true);
    withPhoto.setDangerMessage("Rockfall");
    return CatalogMapper.localise(
        Fixtures.changes(
            42,
            withPhoto,
            Fixtures.attraction(closed, StatusEnum.CLOSED, 45.0, 25.0, "Închis", "Closed", null),
            Fixtures.attraction(
                removed, StatusEnum.REMOVED, 45.1, 25.1, "Șters", "Removed", null)));
  }

  @Test
  void translatesEveryAttractionIntoBothLanguages() {
    Map<Language, Catalog> catalogs = localise();

    CatalogAttraction ro = catalogs.get(Language.RO).attractions().get(0);
    CatalogAttraction en = catalogs.get(Language.EN).attractions().get(0);
    assertThat(ro.name()).isEqualTo("Castelul Peleș");
    assertThat(ro.description()).isEqualTo("Descriere Castelul Peleș");
    assertThat(ro.history()).isNull();
    assertThat(en.name()).isEqualTo("Peleș Castle");
    assertThat(en.history()).isEqualTo("History of Peleș Castle");
  }

  @Test
  void keepsTheNonTextFieldsOfTheAttraction() {
    CatalogAttraction a = localise().get(Language.RO).attractions().get(0);

    assertThat(a.id()).isEqualTo(peles);
    assertThat(a.status()).isEqualTo("open");
    assertThat(a.lat()).isEqualTo(Fixtures.PELES_LAT);
    assertThat(a.lon()).isEqualTo(Fixtures.PELES_LON);
    assertThat(a.pointValue()).isEqualTo(10);
    assertThat(a.visitMinutes()).isEqualTo(15);
    assertThat(a.dangerFlag()).isTrue();
    assertThat(a.dangerMessage()).isEqualTo("Rockfall");
    assertThat(a.dangerRadiusM()).isEqualTo(100);
    assertThat(a.qrVersion()).isEqualTo(1);
    assertThat(a.photoKey()).isEqualTo("attractions/" + peles + "/a.webp");
  }

  @Test
  void dropsRemovedAttractionsButKeepsClosedOnesAndTheVersion() {
    Map<Language, Catalog> catalogs = localise();

    for (Language language : Language.values()) {
      Catalog catalog = catalogs.get(language);
      assertThat(catalog.version()).isEqualTo(42);
      assertThat(catalog.attractions())
          .extracting(CatalogAttraction::id)
          .containsExactly(peles, closed);
      assertThat(catalog.attractions().get(1).status()).isEqualTo("closed");
    }
  }
}
