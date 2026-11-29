package ro.upb.traveler.tourist.auth;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Status of a tourist account (app_users.status). */
public enum AccountStatus {
  PROFILE_PENDING("profile_pending"),
  ACTIVE("active"),
  DEACTIVATED("deactivated");

  private final String value;

  AccountStatus(String value) {
    this.value = value;
  }

  /** The value stored in the database and sent to the app. */
  @JsonValue
  public String value() {
    return value;
  }

  public static AccountStatus fromValue(String value) {
    return Arrays.stream(values())
        .filter(status -> status.value.equals(value))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Unknown account status: " + value));
  }
}
