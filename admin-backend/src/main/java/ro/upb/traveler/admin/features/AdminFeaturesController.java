package ro.upb.traveler.admin.features;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.security.StaffAuthentication;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * The feature flags of the admin backend (the parts of the admin web app that depend on a failing
 * service). {@code GET /admin/features} is open to every staff role, so each role sees the banner
 * of the features it uses; it only says whether a feature is on and, if not, the coarse reason. The
 * detail (note, manual or automatic) is in {@code GET /admin/features/details}, and switching a
 * flag is for Traveler Administration only; the rules are in the access table of {@code
 * SecurityConfig}. The flags of the tourist app are in the tourist database.
 */
@RestController
@RequestMapping("/admin/features")
class AdminFeaturesController {

  private final FeatureFlagService flags;
  private final FeatureAdminService admin;

  AdminFeaturesController(FeatureFlagService flags, FeatureAdminService admin) {
    this.flags = flags;
    this.admin = admin;
  }

  /**
   * Which features are on, for the "temporarily unavailable" state of the web app. Answered from
   * memory.
   */
  @GetMapping
  PublicFeaturesResponse list() {
    return new PublicFeaturesResponse(
        flags.flags().stream().map(PublicFlag::of).toList(), flags.updatedAt());
  }

  /** The flags with their stored reason and whether an administrator set them. */
  @GetMapping("/details")
  FeaturesResponse details() {
    return new FeaturesResponse(
        flags.flags().stream().map(FlagResponse::of).toList(), flags.updatedAt());
  }

  /**
   * Switches a feature on or off by hand. The health monitor does not touch such a flag until it is
   * released.
   */
  @PutMapping("/{key}")
  FlagResponse set(
      @PathVariable String key, @Valid @RequestBody FlagInput input, StaffAuthentication auth) {
    Feature feature = feature(key);
    return FlagResponse.of(admin.set(feature, input.enabled(), input.reason(), auth.getStaff()));
  }

  /** Hands the flag back to the health monitor. */
  @DeleteMapping("/{key}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void release(@PathVariable String key, StaffAuthentication auth) {
    admin.release(feature(key), auth.getStaff());
  }

  private static Feature feature(String key) {
    return Feature.fromKey(key)
        .orElseThrow(() -> ApiErrors.notFound("FEATURE_NOT_FOUND", "There is no feature " + key));
  }

  record FlagInput(@NotNull Boolean enabled, @Size(max = 200) String reason) {}

  record PublicFeaturesResponse(List<PublicFlag> flags, Instant updatedAt) {}

  /**
   * @param reason null while the feature is on; {@code maintenance} when an administrator switched
   *     it off, {@code unavailable} when a failing dependency did. The stored note and the name of
   *     the dependency stay out of this answer.
   */
  record PublicFlag(String key, boolean enabled, String reason) {
    static PublicFlag of(FeatureFlag flag) {
      String reason = null;
      if (!flag.enabled()) {
        reason = flag.isManual() ? "maintenance" : "unavailable";
      }
      return new PublicFlag(flag.key(), flag.enabled(), reason);
    }
  }

  record FeaturesResponse(List<FlagResponse> flags, Instant updatedAt) {}

  /**
   * @param manual true when an administrator set it; the monitor leaves it alone
   */
  record FlagResponse(String key, boolean enabled, String reason, boolean manual) {
    static FlagResponse of(FeatureFlag flag) {
      return new FlagResponse(flag.key(), flag.enabled(), flag.reason(), flag.isManual());
    }
  }
}
