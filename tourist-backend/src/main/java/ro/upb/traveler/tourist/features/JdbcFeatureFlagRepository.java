package ro.upb.traveler.tourist.features;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcFeatureFlagRepository implements FeatureFlagRepository {

  private final JdbcClient jdbc;

  JdbcFeatureFlagRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<FeatureFlag> findAll() {
    return jdbc.sql("select key, enabled, reason, updated_at from feature_flags order by key")
        .query((rs, row) ->
            new FeatureFlag(
                rs.getString("key"),
                rs.getBoolean("enabled"),
                rs.getString("reason"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  @Override
  public boolean saveAutomatic(String key, boolean enabled, String reason) {
    return jdbc.sql(
                """
                insert into feature_flags (key, enabled, reason, updated_at)
                values (:key, :enabled, :reason, now())
                on conflict (key) do update
                set enabled = excluded.enabled, reason = excluded.reason, updated_at = now()
                where feature_flags.reason is null or feature_flags.reason not like 'manual:%'
                """)
            .param("key", key)
            .param("enabled", enabled)
            .param("reason", reason)
            .update()
        > 0;
  }
}
