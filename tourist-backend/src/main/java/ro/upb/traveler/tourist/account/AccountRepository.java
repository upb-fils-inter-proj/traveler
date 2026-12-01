package ro.upb.traveler.tourist.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and changes the status of app_users for the account operations. */
@Repository
class AccountRepository {

  private static final String SUMMARY =
      """
      select u.id, u.status, u.created_at, u.last_login_at,
             p.first_name, p.last_name, p.phone_e164
      from app_users u
      left join user_profiles p on p.user_id = u.id
      """;

  private final JdbcClient jdbc;

  AccountRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** Newest first. A blank query lists everyone. */
  AccountPage list(String query, int page, int size) {
    String filter = "";
    String pattern = null;
    if (query != null && !query.isBlank()) {
      pattern = "%" + escapeLike(query.trim().toLowerCase()) + "%";
      filter =
          """
          where lower(p.first_name) like :pattern escape '\\'
             or lower(p.last_name) like :pattern escape '\\'
             or u.id::text like :pattern escape '\\'
          """;
    }
    var count =
        jdbc.sql(
            "select count(*) from app_users u left join user_profiles p on p.user_id = u.id "
                + filter);
    var rows =
        jdbc.sql(
            SUMMARY + filter + " order by u.created_at desc, u.id desc limit :size offset :offset");
    if (pattern != null) {
      count = count.param("pattern", pattern);
      rows = rows.param("pattern", pattern);
    }
    long total = count.query(Long.class).single();
    List<AccountSummary> items =
        rows.param("size", size)
            .param("offset", (long) page * size)
            .query((rs, n) -> map(rs))
            .list();
    return new AccountPage(items, page, size, total, (int) ((total + size - 1) / size));
  }

  Optional<AccountSummary> find(UUID id) {
    return jdbc.sql(SUMMARY + " where u.id = :id")
        .param("id", id)
        .query((rs, n) -> map(rs))
        .optional();
  }

  /** Sets the status to deactivated. Does nothing for an account that already is. */
  void deactivate(UUID id) {
    jdbc.sql(
            "update app_users set status = 'deactivated' where id = :id and status <> 'deactivated'")
        .param("id", id)
        .update();
  }

  /**
   * Moves a deactivated account back to active, or to profile_pending without a profile. An account
   * whose owner asked for deletion stays deactivated: the erasure goes on.
   */
  void reactivate(UUID id) {
    jdbc.sql(
            """
            update app_users u
            set status = case
              when exists (select 1 from user_profiles p where p.user_id = u.id) then 'active'
              else 'profile_pending' end
            where u.id = :id and u.status = 'deactivated' and u.deletion_requested_at is null
            """)
        .param("id", id)
        .update();
  }

  /**
   * Deactivates the account and records the request time of its deletion, once: a second request
   * keeps the first time. Empty when the account does not exist.
   */
  Optional<Instant> requestDeletion(UUID id) {
    return jdbc.sql(
            """
            update app_users
            set status = 'deactivated',
                deletion_requested_at = coalesce(deletion_requested_at, now())
            where id = :id
            returning deletion_requested_at
            """)
        .param("id", id)
        .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant())
        .optional();
  }

  /**
   * Accounts whose deletion was requested before the cutoff and that have no export in progress
   * (one that started after {@code runningSince}).
   */
  List<UUID> findDueForErasure(Instant cutoff, Instant runningSince) {
    return jdbc.sql(
            """
            select u.id from app_users u
            where u.deletion_requested_at < :cutoff
              and not exists (select 1 from data_exports e
                              where e.user_id = u.id and e.status = 'running'
                                and e.started_at > :runningSince)
            order by u.deletion_requested_at
            """)
        .param("cutoff", OffsetDateTime.ofInstant(cutoff, java.time.ZoneOffset.UTC))
        .param("runningSince", OffsetDateTime.ofInstant(runningSince, java.time.ZoneOffset.UTC))
        .query(UUID.class)
        .list();
  }

  boolean hasExports(UUID userId) {
    return jdbc.sql("select exists (select 1 from data_exports where user_id = :id)")
        .param("id", userId)
        .query(Boolean.class)
        .single();
  }

  /**
   * Deletes the account; every table that references it deletes its rows through the foreign keys'
   * cascades. Only an account with a deletion request is deleted. In the same statement (so, in one
   * transaction) the OIDC subject goes into pending_identity_deletions, because the identity at
   * authentik is deleted afterwards and its subject would otherwise be lost with the row.
   */
  boolean erase(UUID id) {
    return jdbc.sql(
                """
                with gone as (
                  delete from app_users where id = :id and deletion_requested_at is not null
                  returning oidc_subject
                ), queued as (
                  insert into pending_identity_deletions (oidc_subject)
                  select oidc_subject from gone
                  on conflict do nothing
                )
                select count(*) from gone
                """)
            .param("id", id)
            .query(Long.class)
            .single()
        > 0;
  }

  /** Subjects whose identity at authentik is still to be deleted, oldest first. */
  List<PendingIdentity> pendingIdentities() {
    return jdbc.sql(
            "select oidc_subject, queued_at from pending_identity_deletions order by queued_at")
        .query((rs, n) ->
            new PendingIdentity(
                rs.getString("oidc_subject"),
                rs.getObject("queued_at", OffsetDateTime.class).toInstant()))
        .list();
  }

  /** The identity is deleted (or can never be): forget the subject. */
  void forgetIdentity(String subject) {
    jdbc.sql("delete from pending_identity_deletions where oidc_subject = :subject")
        .param("subject", subject)
        .update();
  }

  record PendingIdentity(String subject, Instant queuedAt) {}

  private static AccountSummary map(ResultSet rs) throws SQLException {
    OffsetDateTime lastLogin = rs.getObject("last_login_at", OffsetDateTime.class);
    return new AccountSummary(
        rs.getObject("id", UUID.class),
        rs.getString("status"),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        lastLogin == null ? null : lastLogin.toInstant(),
        rs.getString("first_name"),
        rs.getString("last_name"),
        PhoneMask.mask(rs.getString("phone_e164")));
  }

  private static String escapeLike(String text) {
    return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }
}
