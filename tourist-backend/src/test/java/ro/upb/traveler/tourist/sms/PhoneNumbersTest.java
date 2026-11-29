package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class PhoneNumbersTest {

  @ParameterizedTest
  @ValueSource(strings = {"+40721234567", "+14155552671", "+4412345678", "+123456789012345"})
  void e164NumbersAreAccepted(String phone) {
    assertThat(PhoneNumbers.normalize(phone)).contains(phone);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "0721234567|+40721234567",
        "0721 234 567|+40721234567",
        "0721-234-567|+40721234567",
        "0721.234.567|+40721234567",
        "  0721 234 567  |+40721234567",
        "+40 721 234 567|+40721234567",
        "+40 (721) 234-567|+40721234567",
        "0040721234567|+40721234567",
        "0044 20 7946 0958|+442079460958"
      })
  void commonWritingsAreNormalised(String raw, String expected) {
    assertThat(PhoneNumbers.normalize(raw)).contains(expected);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "   ",
        "721234567",
        "0212345678",
        "072123456",
        "07212345678",
        "+0721234567",
        "+4072123",
        "+1234567890123456",
        "+40abc234567",
        "++40721234567",
        "40721234567",
        "+40721234567x"
      })
  void everythingElseIsRefused(String raw) {
    assertThat(PhoneNumbers.normalize(raw)).isEmpty();
  }

  @Test
  void maskKeepsTheStartAndTheEnd() {
    assertThat(PhoneNumbers.mask("+40721234678")).isEqualTo("+4072****678");
    assertThat(PhoneNumbers.mask("+14155552671")).isEqualTo("+1415****671");
    assertThat(PhoneNumbers.mask("+4412345678")).isEqualTo("+44****78");
    assertThat(PhoneNumbers.mask("+1234567")).isEqualTo("+12****67");
  }
}
