package ro.upb.traveler.tourist.profile;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import ro.upb.traveler.tourist.auth.AccountStatus;

/** Reads and writes user_profiles, and moves the account out of profile_pending. */
@Repository
class ProfileRepository {

  private static final String SELECT =
      """
      select p.user_id, p.first_name, p.last_name, p.phone_e164, p.phone_verified_at,
             p.age_confirmed_at, p.language, p.points_balance, u.status
      from user_profiles p
      join app_users u on u.id = p.user_id
      """;

  private final JdbcClient jdbc;

  ProfileRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  Optional<UserProfile> findByUserId(UUID userId) {
    return jdbc.sql(SELECT + " where p.user_id = :userId")
        .param("userId", userId)
        .query((rs, row) -> map(rs))
        .optional();
  }

  /** The user whose profile has this phone number, if any. */
  Optional<UUID> findUserIdByPhone(String phoneE164) {
    return jdbc.sql("select user_id from user_profiles where phone_e164 = :phone")
        .param("phone", phoneE164)
        .query(UUID.class)
        .optional();
  }

  /**
   * Creates the profile, or replaces the editable fields of an existing one. The phone and the age
   * are confirmed now, so both timestamps are set to now(). A null language keeps the current one,
   * or becomes 'ro' on insert. The points balance is never touched.
   *
   * @throws org.springframework.dao.DuplicateKeyException if another profile has the phone number
   */
  void upsert(UUID userId, String firstName, String lastName, String phoneE164, String language) {
    jdbc.sql(
            """
            insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                       phone_verified_at, age_confirmed_at, language)
            values (:userId, :firstName, :lastName, :phone, now(), now(), coalesce(:language, 'ro'))
            on conflict (user_id) do update
              set first_name = excluded.first_name,
                  last_name = excluded.last_name,
                  phone_e164 = excluded.phone_e164,
                  phone_verified_at = excluded.phone_verified_at,
                  age_confirmed_at = excluded.age_confirmed_at,
                  language = coalesce(:language, user_profiles.language)
            """)
        .param("userId", userId)
        .param("firstName", firstName)
        .param("lastName", lastName)
        .param("phone", phoneE164)
        .param("language", language, java.sql.Types.VARCHAR)
        .update();
  }

  /** profile_pending becomes active. Any other status is left as it is. */
  boolean activate(UUID userId) {
    return jdbc.sql(
                "update app_users set status = 'active'"
                    + " where id = :userId and status = 'profile_pending'")
            .param("userId", userId)
            .update()
        > 0;
  }

  private static UserProfile map(ResultSet rs) throws SQLException {
    return new UserProfile(
        rs.getObject("user_id", UUID.class),
        rs.getString("first_name"),
        rs.getString("last_name"),
        rs.getString("phone_e164"),
        rs.getObject("phone_verified_at", java.time.OffsetDateTime.class).toInstant(),
        rs.getObject("age_confirmed_at", java.time.OffsetDateTime.class).toInstant(),
        rs.getString("language"),
        rs.getInt("points_balance"),
        AccountStatus.fromValue(rs.getString("status")));
  }
}
