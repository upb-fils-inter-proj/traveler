package ro.upb.traveler.tourist.account;

/**
 * Hides a phone number for the administrators: the list shows just enough to tell accounts apart.
 */
final class PhoneMask {

  private PhoneMask() {}

  /**
   * {@code +40712345123} becomes {@code +40 7** *** 123}. Other numbers show only the last 3
   * digits: {@code +4915123456789} becomes {@code +********** 789}. Null stays null.
   */
  static String mask(String e164) {
    if (e164 == null) {
      return null;
    }
    String digits = e164.replaceAll("\\D", "");
    String last3 = digits.length() >= 3 ? digits.substring(digits.length() - 3) : "";
    if (e164.matches("\\+40\\d{9}")) {
      return "+40 " + digits.charAt(2) + "** *** " + last3;
    }
    return "+"
        + "*".repeat(digits.length() - last3.length())
        + (last3.isEmpty() ? "" : " " + last3);
  }
}
