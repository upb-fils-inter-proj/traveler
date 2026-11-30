package ro.upb.traveler.tourist.rewards;

import java.util.Map;

/** A refused redemption. Nothing was written. */
class RedemptionException extends RuntimeException {

  private final RedemptionError error;
  private final Map<String, Object> properties;

  RedemptionException(RedemptionError error) {
    this(error, Map.of());
  }

  /** {@code properties} are added to the error answer, e.g. {@code missingPoints}. */
  RedemptionException(RedemptionError error, Map<String, Object> properties) {
    super(error.detail);
    this.error = error;
    this.properties = properties;
  }

  RedemptionError error() {
    return error;
  }

  Map<String, Object> properties() {
    return properties;
  }
}
