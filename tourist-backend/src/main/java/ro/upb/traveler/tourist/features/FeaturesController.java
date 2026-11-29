package ro.upb.traveler.tourist.features;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /features}: which features are on, for the "temporarily unavailable" state of the app.
 * Any signed-in tourist may call it, also one whose profile is not complete. The flags come from
 * memory, so the answer takes a few milliseconds.
 */
@RestController
public class FeaturesController {

  private final FeatureFlagService flags;

  FeaturesController(FeatureFlagService flags) {
    this.flags = flags;
  }

  @GetMapping("/features")
  FeaturesDto list() {
    return new FeaturesDto(flags.flags().stream().map(FlagDto::of).toList(), flags.updatedAt());
  }

  record FeaturesDto(List<FlagDto> flags, Instant updatedAt) {}

  /**
   * @param reason null while the feature is on; {@code maintenance} when an administrator switched
   *     it off, {@code unavailable} when a failing dependency did. The details stay in the database
   *     and the log.
   */
  record FlagDto(String key, boolean enabled, String reason) {
    static FlagDto of(FeatureFlag flag) {
      String reason = null;
      if (!flag.enabled()) {
        reason = flag.isManual() ? "maintenance" : "unavailable";
      }
      return new FlagDto(flag.key(), flag.enabled(), reason);
    }
  }
}
