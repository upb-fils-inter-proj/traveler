package ro.upb.traveler.tourist.outbox;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Events carry no user identity. The sender refuses to send a payload with a field that looks like
 * one.
 */
final class Anonymity {

  /** Field names without separators and in lower case. */
  private static final Set<String> IDENTITY_FIELDS =
      Set.of(
          "userid",
          "user",
          "accountid",
          "account",
          "sub",
          "subject",
          "profileid",
          "touristid",
          "deviceid",
          "email",
          "username",
          "name",
          "phone",
          "pushtoken");

  private Anonymity() {}

  /** The name of the first field that looks like user identity, or null. */
  static String identityField(Object value) {
    if (value instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        String key = String.valueOf(entry.getKey());
        if (IDENTITY_FIELDS.contains(normalize(key))) {
          return key;
        }
        String nested = identityField(entry.getValue());
        if (nested != null) {
          return nested;
        }
      }
    } else if (value instanceof Collection<?> items) {
      for (Object item : items) {
        String nested = identityField(item);
        if (nested != null) {
          return nested;
        }
      }
    }
    return null;
  }

  private static String normalize(String key) {
    return key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
  }
}
