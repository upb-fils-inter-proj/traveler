package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CoordinatesTest {

  @Test
  void noParametersMeansNoPosition() {
    assertThat(Coordinates.optional(null, null)).isNull();
  }

  @Test
  void acceptsPositionsInRangeIncludingTheLimits() {
    assertThat(Coordinates.optional(45.3599, 25.5427)).isEqualTo(new Coordinates(45.3599, 25.5427));
    assertThat(Coordinates.required(-90.0, -180.0)).isEqualTo(new Coordinates(-90, -180));
    assertThat(Coordinates.required(90.0, 180.0)).isEqualTo(new Coordinates(90, 180));
  }

  @ParameterizedTest
  @CsvSource({"90.0001,10", "-90.1,10", "10,180.5", "10,-181", "NaN,10", "10,Infinity"})
  void rejectsPositionsOutOfRange(double lat, double lon) {
    assertThatThrownBy(() -> Coordinates.required(lat, lon))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> Coordinates.optional(lat, lon))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void rejectsOneCoordinateWithoutTheOther() {
    assertThatThrownBy(() -> Coordinates.optional(45.0, null))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("together");
    assertThatThrownBy(() -> Coordinates.optional(null, 25.0))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> Coordinates.required(null, null))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void languageIsRoOrEn() {
    assertThat(Language.parse("ro")).isEqualTo(Language.RO);
    assertThat(Language.parse("en")).isEqualTo(Language.EN);
    assertThatThrownBy(() -> Language.parse("fr")).isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> Language.parse("RO")).isInstanceOf(InvalidRequestException.class);
  }
}
