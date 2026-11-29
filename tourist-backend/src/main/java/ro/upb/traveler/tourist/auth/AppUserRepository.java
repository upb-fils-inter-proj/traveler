package ro.upb.traveler.tourist.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes app_users. */
@Repository
class AppUserRepository {

  private final JdbcClient jdbc;

  AppUserRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Creates the account on the first login and returns it. last_login_at is set at most once an
   * hour, and not at all for a deactivated account.
   */
  AppUser upsertOnLogin(String issuer, String subject) {
    return jdbc.sql(
            """
            insert into app_users (oidc_issuer, oidc_subject, last_login_at)
            values (:issuer, :subject, now())
            on conflict (oidc_issuer, oidc_subject) do update
              set last_login_at = case
                when app_users.status <> 'deactivated'
                     and (app_users.last_login_at is null
                          or app_users.last_login_at < now() - interval '1 hour')
                  then now()
                else app_users.last_login_at
              end
            returning id, status,
              exists (select 1 from user_profiles p where p.user_id = app_users.id) as has_profile
            """)
        .param("issuer", issuer)
        .param("subject", subject)
        .query((rs, row) -> map(rs))
        .single();
  }

  Optional<AppUser> findByIdentity(String issuer, String subject) {
    return jdbc.sql(SELECT + " where u.oidc_issuer = :issuer and u.oidc_subject = :subject")
        .param("issuer", issuer)
        .param("subject", subject)
        .query((rs, row) -> map(rs))
        .optional();
  }

  Optional<AppUser> findById(UUID id) {
    return jdbc.sql(SELECT + " where u.id = :id")
        .param("id", id)
        .query((rs, row) -> map(rs))
        .optional();
  }

  /** The token identity of an account, to drop its cache entries. */
  Optional<Identity> findIdentityById(UUID id) {
    return jdbc.sql("select oidc_issuer, oidc_subject from app_users where id = :id")
        .param("id", id)
        .query((rs, row) -> new Identity(rs.getString("oidc_issuer"), rs.getString("oidc_subject")))
        .optional();
  }

  record Identity(String issuer, String subject) {}

  private static final String SELECT =
      """
      select u.id, u.status,
        exists (select 1 from user_profiles p where p.user_id = u.id) as has_profile
      from app_users u
      """;

  private static AppUser map(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new AppUser(
        rs.getObject("id", UUID.class),
        AccountStatus.fromValue(rs.getString("status")),
        rs.getBoolean("has_profile"));
  }
}
