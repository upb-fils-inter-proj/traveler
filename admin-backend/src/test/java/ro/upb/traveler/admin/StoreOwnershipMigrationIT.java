package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The V8 migration on data written by version 7: a store with one staff account becomes a store
 * with many, and every reward ends up owned by exactly one store. The database is built up to
 * version 7, filled the way the old application filled it, and then migrated.
 */
@Testcontainers
class StoreOwnershipMigrationIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  private JdbcTemplate jdbc;
  private Flyway flyway;

  @BeforeEach
  void freshDatabaseAtVersion7() {
    DriverManagerDataSource dataSource =
        new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    jdbc = new JdbcTemplate(dataSource);
    flyway = Flyway.configure().dataSource(dataSource).cleanDisabled(false).load();
    flyway.clean();
    Flyway.configure().dataSource(dataSource).target("7").load().migrate();
  }

  private void migrate() {
    flyway.migrate();
  }

  private UUID account(String email, String role) {
    return jdbc.queryForObject(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role) values "
            + "('https://auth.example/admin/', ?, ?, ?) returning id",
        UUID.class,
        "sub-" + email,
        email,
        role);
  }

  /** A store of the old model: one partner account, created at the given time. */
  private UUID store(String name, String createdAt, String status) {
    UUID staff = account(name.toLowerCase().replace(' ', '-') + "@example.ro", "partner");
    return jdbc.queryForObject(
        "insert into partners (staff_user_id, store_name, address, location, contact_email, status, created_at) "
            + "values (?, ?, 'Strada 1', ST_SetSRID(ST_MakePoint(25.55, 45.35), 4326)::geography, "
            + "'c@example.ro', ?, ?::timestamptz) returning id",
        UUID.class,
        staff,
        name,
        status,
        createdAt);
  }

  private UUID reward(String title, boolean active) {
    return jdbc.queryForObject(
        "insert into rewards (title, description, point_cost, voucher_valid_days, active, version) "
            + "values (?, 'A reward', 100, 30, ?, nextval('reward_version_seq')) returning id",
        UUID.class,
        title,
        active);
  }

  private void offer(UUID reward, UUID store) {
    jdbc.update(
        "insert into reward_assignments (reward_id, partner_id) values (?, ?)", reward, store);
  }

  private void removed(UUID reward, UUID store, String reason) {
    jdbc.update(
        "insert into reward_assignments (reward_id, partner_id, status, removal_reason, removed_at) "
            + "values (?, ?, 'removed', ?, now())",
        reward,
        store,
        reason);
  }

  private UUID ownerOf(UUID reward) {
    return jdbc.queryForObject("select partner_id from rewards where id = ?", UUID.class, reward);
  }

  private Map<String, Object> assignment(UUID reward, UUID store) {
    return jdbc.queryForMap(
        "select status, removal_reason, removed_by from reward_assignments "
            + "where reward_id = ? and partner_id = ?",
        reward,
        store);
  }

  private long versionOf(UUID reward) {
    return jdbc.queryForObject("select version from rewards where id = ?", Long.class, reward);
  }

  @Test
  void theExistingStoreKeepsItsAccountWhichNowPointsAtTheStore() {
    // The shape of the test server: one store, linked to the test partner, no rewards.
    UUID testStore = store("Test store", "2026-11-01T10:00:00Z", "active");
    UUID admin = account("root@example.ro", "traveler_admin");
    UUID lonely = account("lonely@example.ro", "partner");

    migrate();

    assertThat(
            jdbc.queryForObject(
                "select partner_id from staff_users where email = 'test-store@example.ro'",
                UUID.class))
        .isEqualTo(testStore);
    assertThat(
            jdbc.queryForObject(
                "select role from staff_users where email = 'test-store@example.ro'", String.class))
        .isEqualTo("partner");
    // Other roles have no store; a partner account that never had one keeps working without one.
    assertThat(
            jdbc.queryForObject(
                "select partner_id from staff_users where id = ?", UUID.class, admin))
        .isNull();
    assertThat(
            jdbc.queryForObject(
                "select partner_id from staff_users where id = ?", UUID.class, lonely))
        .isNull();
    assertThat(
            jdbc.queryForList(
                "select column_name from information_schema.columns "
                    + "where table_name = 'partners' and column_name = 'staff_user_id'"))
        .isEmpty();
    assertThat(jdbc.queryForObject("select count(*) from rewards", Integer.class)).isZero();
  }

  @Test
  void aStoreNowHasManyAccountsOfBothPartnerRoles() {
    UUID testStore = store("Test store", "2026-11-01T10:00:00Z", "active");
    migrate();

    jdbc.update(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role, partner_id) values "
            + "('https://auth.example/admin/', 'admin-sub', 'admin@example.ro', 'partner_admin', ?), "
            + "('https://auth.example/admin/', 'admin2-sub', 'admin2@example.ro', 'partner_admin', ?)",
        testStore,
        testStore);

    assertThat(
            jdbc.queryForObject(
                "select count(*) from staff_users where partner_id = ?", Integer.class, testStore))
        .isEqualTo(3);
    assertThatThrownBy(() ->
            jdbc.update(
                "insert into staff_users (oidc_issuer, oidc_subject, email, role, partner_id) values "
                    + "('https://auth.example/admin/', 'c-sub', 'c@example.ro', 'city_admin', ?)",
                testStore))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void
      eachRewardGoesToTheOldestActiveStoreThatOfferedItAndTheOtherLocationsAreRemovedWithAReason() {
    UUID oldest = store("Cafe Oldest", "2026-01-01T00:00:00Z", "active");
    UUID middle = store("Cafe Middle", "2026-02-01T00:00:00Z", "active");
    UUID closed = store("Cafe Closed", "2025-12-01T00:00:00Z", "deactivated");
    UUID voucherReward = reward("Free coffee", true);
    // Offered at three stores; the deactivated one is the oldest but is not preferred.
    offer(voucherReward, middle);
    offer(voucherReward, oldest);
    offer(voucherReward, closed);
    jdbc.update(
        "insert into redemptions_log (voucher_id, reward_id, partner_id, validated_by) "
            + "select gen_random_uuid(), ?, ?, id from staff_users limit 1",
        voucherReward,
        middle);
    long before = versionOf(voucherReward);

    migrate();

    assertThat(ownerOf(voucherReward)).isEqualTo(oldest);
    assertThat(assignment(voucherReward, oldest)).containsEntry("status", "active");
    for (UUID other : List.of(middle, closed)) {
      Map<String, Object> row = assignment(voucherReward, other);
      assertThat(row).containsEntry("status", "removed");
      assertThat((String) row.get("removal_reason")).startsWith("Removed automatically");
      assertThat(row.get("removed_by")).isNull();
    }
    // Still an active reward, now with exactly one location.
    assertThat(
            jdbc.queryForObject(
                "select active from rewards where id = ?", Boolean.class, voucherReward))
        .isTrue();
    assertThat(versionOf(voucherReward)).isGreaterThan(before);
    // Nothing is lost: the redemption history of the reward is intact.
    assertThat(
            jdbc.queryForObject(
                "select count(*) from redemptions_log where reward_id = ?",
                Integer.class,
                voucherReward))
        .isEqualTo(1);
    // The removal history of Traveler Administration shows the automatic removals.
    assertThat(
            jdbc.queryForObject(
                "select count(*) from reward_assignments where reward_id = ? and status = 'removed'",
                Integer.class,
                voucherReward))
        .isEqualTo(2);
  }

  @Test
  void aRewardOnlyOfferedAtADeactivatedStoreStaysWithThatStore() {
    UUID open = store("Cafe Open", "2026-01-01T00:00:00Z", "active");
    UUID closed = store("Cafe Closed", "2026-02-01T00:00:00Z", "deactivated");
    UUID reward = reward("Old offer", true);
    offer(reward, closed);
    removed(reward, open, "The machine is broken");

    migrate();

    assertThat(ownerOf(reward)).isEqualTo(closed);
    assertThat(assignment(reward, closed)).containsEntry("status", "active");
    // The earlier removal keeps its own reason.
    assertThat(assignment(reward, open)).containsEntry("removal_reason", "The machine is broken");
  }

  @Test
  void aRewardWhoseLocationsWereAllRemovedIsDeactivatedAndKeepsItsHistory() {
    UUID first = store("Cafe First", "2026-01-01T00:00:00Z", "active");
    UUID second = store("Cafe Second", "2026-02-01T00:00:00Z", "active");
    UUID reward = reward("Gone offer", true);
    removed(reward, second, "Out of stock for good");
    removed(reward, first, "The machine is broken");

    migrate();

    assertThat(ownerOf(reward)).isEqualTo(first);
    assertThat(
            jdbc.queryForObject("select active from rewards where id = ?", Boolean.class, reward))
        .isFalse();
    assertThat(assignment(reward, first)).containsEntry("removal_reason", "The machine is broken");
    assertThat(assignment(reward, second)).containsEntry("removal_reason", "Out of stock for good");
  }

  @Test
  void aRewardNobodyOfferedGoesToTheOldestStoreDeactivatedWithAnExplanation() {
    UUID oldest = store("Cafe Oldest", "2026-01-01T00:00:00Z", "active");
    store("Cafe Younger", "2026-02-01T00:00:00Z", "active");
    UUID orphan = reward("Never offered", true);

    migrate();

    assertThat(ownerOf(orphan)).isEqualTo(oldest);
    assertThat(
            jdbc.queryForObject("select active from rewards where id = ?", Boolean.class, orphan))
        .isFalse();
    Map<String, Object> row = assignment(orphan, oldest);
    assertThat(row).containsEntry("status", "removed");
    assertThat((String) row.get("removal_reason")).startsWith("Deactivated automatically");
  }

  @Test
  void aDeactivatedRewardStaysDeactivatedAndEveryRewardTakesANewVersion() {
    UUID oldest = store("Cafe Oldest", "2026-01-01T00:00:00Z", "active");
    UUID other = store("Cafe Other", "2026-02-01T00:00:00Z", "active");
    UUID off = reward("Switched off", false);
    UUID on = reward("Switched on", true);
    offer(off, other);
    offer(off, oldest);
    offer(on, other);
    long maxBefore = Math.max(versionOf(off), versionOf(on));

    migrate();

    assertThat(ownerOf(off)).isEqualTo(oldest);
    assertThat(ownerOf(on)).isEqualTo(other);
    assertThat(jdbc.queryForObject("select active from rewards where id = ?", Boolean.class, off))
        .isFalse();
    assertThat(versionOf(off)).isGreaterThan(maxBefore);
    assertThat(versionOf(on)).isGreaterThan(maxBefore);
    assertThat(versionOf(off)).isNotEqualTo(versionOf(on));
    // The sequence keeps counting above them, so the next change is seen by the tourist backend.
    assertThat(jdbc.queryForObject("select nextval('reward_version_seq')", Long.class))
        .isGreaterThan(Math.max(versionOf(off), versionOf(on)));
  }

  @Test
  void afterTheMigrationAnActiveRewardCanBeOfferedAtOneStoreOnly() {
    UUID a = store("Cafe A", "2026-01-01T00:00:00Z", "active");
    UUID b = store("Cafe B", "2026-02-01T00:00:00Z", "active");
    UUID reward = reward("Coffee", true);
    offer(reward, a);
    migrate();

    assertThatThrownBy(() -> offer(reward, b)).isInstanceOf(DuplicateKeyException.class);
    assertThatThrownBy(() ->
            jdbc.update(
                "insert into rewards (title, description, point_cost, voucher_valid_days, version) "
                    + "values ('No store', 'x', 10, 30, 1)"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void rewardsWithoutAnyStoreStopTheMigrationInsteadOfLosingThem() {
    reward("Nobody can own it", true);

    assertThatThrownBy(this::migrate)
        .isInstanceOf(FlywayException.class)
        .hasMessageContaining("no partner store");
  }

  @Test
  void noRewardsAndNoStoresMigrateWithoutProblems() {
    migrate();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '8' and success",
                Integer.class))
        .isEqualTo(1);
  }
}
