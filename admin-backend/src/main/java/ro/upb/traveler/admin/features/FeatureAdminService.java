package ro.upb.traveler.admin.features;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.security.StaffUser;

/** Setting and releasing a flag by hand, with one audit row per change. */
@Service
public class FeatureAdminService {

  private static final String ENTITY_TYPE = "feature_flag";

  private final FeatureFlagService flags;
  private final AuditLog audit;
  private final TransactionOperations tx;

  public FeatureAdminService(FeatureFlagService flags, AuditLog audit, TransactionOperations tx) {
    this.flags = flags;
    this.audit = audit;
    this.tx = tx;
  }

  FeatureFlag set(Feature feature, boolean enabled, String note, StaffUser actor) {
    tx.executeWithoutResult(status -> {
      flags.setManual(feature, enabled, note);
      Map<String, Object> details = new LinkedHashMap<>();
      details.put("enabled", enabled);
      details.put("reason", flag(feature).reason());
      audit.record(actor.id(), "feature.set", ENTITY_TYPE, feature.key(), details);
    });
    return flag(feature);
  }

  void release(Feature feature, StaffUser actor) {
    tx.executeWithoutResult(status -> {
      flags.release(feature);
      audit.record(actor.id(), "feature.release", ENTITY_TYPE, feature.key(), Map.of());
    });
  }

  FeatureFlag flag(Feature feature) {
    return flags.flags().get(feature.ordinal());
  }
}
