package ro.upb.traveler.admin.features;

import java.util.List;

public interface FeatureFlagRepository {

  List<FeatureFlag> findAll();

  /**
   * Writes the flag unless it was set by hand (reason starting with {@code manual:}), in one
   * statement, so that a change made by an administrator at the same moment is never overwritten.
   *
   * @return false when the flag is manual and was left as it is
   */
  boolean saveAutomatic(String key, boolean enabled, String reason);

  /** Writes the flag whatever it was; the reason must start with {@code manual:}. */
  void saveManual(String key, boolean enabled, String reason);

  /** Removes the row: the feature is on again, and the health monitor decides from then on. */
  void delete(String key);
}
