package ro.upb.traveler.tourist.push;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The table device_tokens. */
@Repository
public class DeviceTokenRepository {

  /** A device of a tourist. */
  public record Device(String platform, String token) {}

  private final JdbcClient jdbc;

  DeviceTokenRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Saves the token for the user. A token that was registered for another account (a phone that
   * changed hands) moves to this one, so a push never goes to the previous owner.
   */
  void upsert(UUID userId, String platform, String token) {
    jdbc.sql(
            """
            insert into device_tokens (user_id, platform, token, last_used_at)
            values (:user, :platform, :token, now())
            on conflict (token) do update
              set user_id = excluded.user_id, platform = excluded.platform, last_used_at = now()
            """)
        .param("user", userId)
        .param("platform", platform)
        .param("token", token)
        .update();
  }

  /** Deletes the token of this user only; true when there was one. */
  boolean delete(UUID userId, String token) {
    return jdbc.sql("delete from device_tokens where user_id = :user and token = :token")
            .param("user", userId)
            .param("token", token)
            .update()
        > 0;
  }

  /** Deletes a token the provider reported as invalid, whoever owns it. */
  public void deleteInvalid(String token) {
    jdbc.sql("delete from device_tokens where token = :token").param("token", token).update();
  }

  public List<Device> devices(UUID userId) {
    return jdbc.sql(
            "select platform, token from device_tokens where user_id = :user order by created_at")
        .param("user", userId)
        .query((rs, row) -> new Device(rs.getString(1), rs.getString(2)))
        .list();
  }
}
