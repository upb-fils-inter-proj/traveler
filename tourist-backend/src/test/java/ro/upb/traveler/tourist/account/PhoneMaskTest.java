package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PhoneMaskTest {

  @Test
  void aRomanianNumberShowsTheContractFormat() {
    assertThat(PhoneMask.mask("+40712345123")).isEqualTo("+40 7** *** 123");
  }

  @Test
  void anotherCountryShowsOnlyTheLastThreeDigits() {
    assertThat(PhoneMask.mask("+4915123456789")).isEqualTo("+********** 789");
  }

  @Test
  void aShortNumberIsHiddenCompletely() {
    assertThat(PhoneMask.mask("+12")).isEqualTo("+**");
  }

  @Test
  void noPhoneStaysNull() {
    assertThat(PhoneMask.mask(null)).isNull();
  }

  @Test
  void theMaskNeverContainsTheMiddleOfTheNumber() {
    String masked = PhoneMask.mask("+40712345678");

    assertThat(masked).doesNotContain("1234", "2345", "3456", "4567");
  }
}
