package ro.upb.traveler.tourist.sms;

import java.util.Optional;
import java.util.regex.Pattern;

/** Phone number rules: E.164 only, plus a few common Romanian ways of writing a number. */
public final class PhoneNumbers {

  /** E.164: a plus, a country code not starting with 0, 8 to 15 digits in all. */
  public static final Pattern E164 = Pattern.compile("^\\+[1-9]\\d{7,14}$");

  private static final Pattern SEPARATORS = Pattern.compile("[\\s\\-.()]");
  private static final Pattern ROMANIAN_NATIONAL_MOBILE = Pattern.compile("^07\\d{8}$");

  private PhoneNumbers() {}

  /**
   * The number in E.164 form, or empty when it is not a valid number. Spaces, dashes, dots and
   * brackets are ignored. Besides E.164 it accepts {@code 00} instead of {@code +} and the Romanian
   * national mobile format {@code 07xx xxx xxx}, which becomes {@code +407xxxxxxxx}. Any other
   * national format is refused: the number must start with {@code +} and the country code.
   */
  public static Optional<String> normalize(String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    String number = SEPARATORS.matcher(raw.strip()).replaceAll("");
    if (number.startsWith("00")) {
      number = "+" + number.substring(2);
    } else if (ROMANIAN_NATIONAL_MOBILE.matcher(number).matches()) {
      number = "+40" + number.substring(1);
    }
    return E164.matcher(number).matches() ? Optional.of(number) : Optional.empty();
  }

  /** For logs: {@code +40721234678} becomes {@code +4072****678}. */
  public static String mask(String phoneE164) {
    int length = phoneE164.length();
    int head = length >= 12 ? 5 : 3;
    int tail = length >= 12 ? 3 : 2;
    if (length <= head + tail) {
      return "****";
    }
    return phoneE164.substring(0, head) + "****" + phoneE164.substring(length - tail);
  }
}
