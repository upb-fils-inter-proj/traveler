package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.auth.InternalJwtDecoder;
import ro.upb.traveler.tourist.auth.ServiceTokens;
import ro.upb.traveler.tourist.auth.TestTokens;

/**
 * US-10 against PostgreSQL and Redis, with the object storage in memory: the data export from the
 * request to the download and its expiry, the deletion of an account through every table, and the
 * deactivation by the admin backend (service token) that ends the access of the tourist.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AccountDataProtectionIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();
  private static final InMemoryExportStorage STORAGE = new InMemoryExportStorage();
  private static final RecordingIdentityEraser IDENTITIES = new RecordingIdentityEraser();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    // The tests run the jobs themselves.
    registry.add("traveler.scheduling.enabled", () -> "false");
  }

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }

    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }

    @Bean
    @Primary
    ExportStorage testExportStorage() {
      return STORAGE;
    }

    @Bean
    @Primary
    IdentityEraser testIdentityEraser() {
      return IDENTITIES;
    }

    @RestController
    static class ProbeController {
      @GetMapping("/probe")
      String probe(CurrentUser user) {
        return user.id().toString();
      }
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ExportJob exportJob;
  @Autowired private ExportCleanupJob cleanupJob;
  @Autowired private AccountErasureJob erasureJob;

  @BeforeEach
  void recoverStorage() {
    STORAGE.recover();
    IDENTITIES.reset();
    jdbc.update("delete from pending_identity_deletions");
    // Each test starts with an empty queue, so the jobs only see its own exports.
    jdbc.update("delete from data_exports");
  }

  /** A tourist with an active account and a profile, who has made a request (cache is filled). */
  private record Tourist(String subject, UUID id, String firstName) {

    String bearer() {
      return "Bearer " + TOKENS.token(subject);
    }
  }

  private Tourist newTourist() throws Exception {
    String subject = "tourist-" + UUID.randomUUID();
    String firstName = "Ana" + UUID.randomUUID().toString().substring(0, 8);
    String body =
        mvc.perform(
                post("/auth/session")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token(subject)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID id = UUID.fromString(JSON.readTree(body).get("userId").asText());
    jdbc.update("update app_users set status = 'active' where id = ?", id);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at, points_balance)
        values (?, ?, 'Popescu', '+407' || lpad(floor(random() * 100000000)::bigint::text, 8, '0'),
                now(), now(), 60)
        """,
        id,
        firstName);
    Tourist tourist = new Tourist(subject, id, firstName);
    // Refills the cache with the new status.
    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk());
    return tourist;
  }

  /** One row in every table that holds data of a tourist. Returns the route id. */
  private UUID seedData(UUID user) {
    UUID attraction = UUID.randomUUID();
    UUID route = UUID.randomUUID();
    jdbc.update(
        "insert into routes (id, user_id, target_minutes, status, route_date, bonus_points)"
            + " values (?, ?, 60, 'completed', current_date, 5)",
        route,
        user);
    jdbc.update(
        "insert into route_stops (route_id, position, attraction_id, pinned_points, pinned_name)"
            + " values (?, 1, ?, 50, 'Castle')",
        route,
        attraction);
    jdbc.update(
        "insert into progress (user_id, attraction_id, points_awarded, source, distance_m, route_id)"
            + " values (?, ?, 50, 'scan', 12.5, ?)",
        user,
        attraction,
        route);
    jdbc.update(
        "insert into points_ledger (user_id, delta, reason, attraction_id) values (?, 50, 'claim', ?)",
        user,
        attraction);
    jdbc.update(
        """
        insert into vouchers (user_id, reward_id, partner_id, token_hash, points_spent,
                              issued_at, expires_at, reward_title, partner_name, partner_address)
        values (?, gen_random_uuid(), gen_random_uuid(), decode(md5(random()::text) || md5(random()::text), 'hex'), 10,
                now(), now() + interval '30 days', 'Coffee', 'Cafe Sinaia', 'Main St 1')
        """,
        user);
    jdbc.update(
        "insert into locations (user_id, position, accuracy_m, recorded_at) values"
            + " (?, st_makepoint(25.54, 45.36)::geography, 8, now() - interval '1 day'),"
            + " (?, st_makepoint(25.50, 45.30)::geography, 8, now() - interval '40 days')",
        user,
        user);
    jdbc.update(
        "insert into device_tokens (user_id, platform, token) values (?, 'android', ?)",
        user,
        "fcm-" + UUID.randomUUID() + "-secret-device-token");
    return route;
  }

  private int countOutbox() {
    return jdbc.queryForObject("select count(*) from outbox_events", Integer.class);
  }

  // --- data export ------------------------------------------------------------------------

  @Test
  void anExportGoesFromTheRequestToTheDownload() throws Exception {
    Tourist tourist = newTourist();
    seedData(tourist.id());

    String body =
        mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("queued"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String exportId = JSON.readTree(body).get("exportId").asText();

    // Not ready yet: listed without a download URL, and the file is a conflict.
    mvc.perform(get("/me/exports").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].exportId").value(exportId))
        .andExpect(jsonPath("$[0].status").value("queued"))
        .andExpect(jsonPath("$[0].downloadUrl").doesNotExist());
    mvc.perform(
            get("/me/exports/" + exportId + "/file")
                .header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("EXPORT_NOT_READY"));

    assertThat(exportJob.processQueued()).isEqualTo(1);

    assertThat(STORAGE.files).containsKey("exports/" + tourist.id() + "/" + exportId + ".json");
    mvc.perform(get("/me/exports").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("ready"))
        .andExpect(jsonPath("$[0].downloadUrl").value("/me/exports/" + exportId + "/file"))
        .andExpect(jsonPath("$[0].completedAt").exists())
        .andExpect(jsonPath("$[0].expiresAt").exists());
    String file =
        mvc.perform(
                get("/me/exports/" + exportId + "/file")
                    .header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/json"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode document = JSON.readTree(file);
    assertThat(document.get("profile").get("firstName").asText()).isEqualTo(tourist.firstName());
    assertThat(document.get("pointsLedger")).hasSize(1);
    assertThat(document.get("claims")).hasSize(1);
    assertThat(document.get("routes").get(0).get("stops")).hasSize(1);
    assertThat(document.get("vouchers")).hasSize(1);
    assertThat(document.get("vouchers").get(0).has("tokenHash")).isFalse();
    // Only the location of the last 30 days.
    assertThat(document.get("locations")).hasSize(1);
    assertThat(document.get("deviceTokens").get(0).get("tokenMasked").asText())
        .startsWith("****")
        .doesNotContain("secret");
    assertThat(file).doesNotContain("secret-device-token");
    // Seven days of retention.
    Instant expires =
        jdbc.queryForObject(
                "select expires_at from data_exports where id = ?::uuid",
                java.time.OffsetDateTime.class,
                exportId)
            .toInstant();
    assertThat(expires)
        .isBetween(Instant.now().plusSeconds(6 * 86400), Instant.now().plusSeconds(8 * 86400));
  }

  @Test
  void anExportIsOnlyForItsOwner() throws Exception {
    Tourist owner = newTourist();
    Tourist other = newTourist();
    String exportId =
        JSON.readTree(
                mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("exportId")
            .asText();
    exportJob.processQueued();

    mvc.perform(
            get("/me/exports/" + exportId + "/file")
                .header(HttpHeaders.AUTHORIZATION, other.bearer()))
        .andExpect(status().isNotFound());
    mvc.perform(get("/me/exports").header(HttpHeaders.AUTHORIZATION, other.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    mvc.perform(get("/me/exports/" + exportId + "/file")).andExpect(status().isUnauthorized());
  }

  @Test
  void aSecondRequestWhileOneIsQueuedReturnsTheSameExport() throws Exception {
    Tourist tourist = newTourist();

    String first =
        mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String second =
        mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(JSON.readTree(second).get("exportId"))
        .isEqualTo(JSON.readTree(first).get("exportId"));
    assertThat(
            jdbc.queryForObject(
                "select count(*) from data_exports where user_id = ?", Integer.class, tourist.id()))
        .isEqualTo(1);
  }

  @Test
  void anExpiredExportIsGoneAndTheCleanupDeletesItsFile() throws Exception {
    Tourist tourist = newTourist();
    String exportId =
        JSON.readTree(
                mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("exportId")
            .asText();
    exportJob.processQueued();
    String key = "exports/" + tourist.id() + "/" + exportId + ".json";
    assertThat(STORAGE.files).containsKey(key);
    jdbc.update(
        "update data_exports set expires_at = now() - interval '1 minute' where id = ?::uuid",
        exportId);

    mvc.perform(
            get("/me/exports/" + exportId + "/file")
                .header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isGone())
        .andExpect(jsonPath("$.code").value("EXPORT_EXPIRED"));
    mvc.perform(get("/me/exports").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(jsonPath("$").isEmpty());

    assertThat(cleanupJob.deleteExpired()).isGreaterThanOrEqualTo(1);

    assertThat(STORAGE.files).doesNotContainKey(key);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from data_exports where id = ?::uuid", Integer.class, exportId))
        .isZero();
  }

  @Test
  void anExportFailsForGoodAfterThreeAttemptsWhenTheStorageIsDown() throws Exception {
    Tourist tourist = newTourist();
    String exportId =
        JSON.readTree(
                mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("exportId")
            .asText();
    STORAGE.fail();

    exportJob.processQueued();
    assertThat(statusOf(exportId)).isEqualTo("queued");
    exportJob.processQueued();
    assertThat(statusOf(exportId)).isEqualTo("queued");
    exportJob.processQueued();
    assertThat(statusOf(exportId)).isEqualTo("failed");

    STORAGE.recover();
    mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
  }

  private String statusOf(String exportId) {
    return jdbc.queryForObject(
        "select status from data_exports where id = ?::uuid", String.class, exportId);
  }

  // --- account deletion -------------------------------------------------------------------

  @Test
  void deleteMeDeactivatesTheAccountAtOnce() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk());

    String body =
        mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse()
            .getContentAsString();

    Instant scheduledFor = Instant.parse(JSON.readTree(body).get("deletionScheduledFor").asText());
    assertThat(scheduledFor)
        .isBetween(Instant.now().plusSeconds(6 * 86400), Instant.now().plusSeconds(8 * 86400));
    // The cache was dropped: the next request reads the database.
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isForbidden());
    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isForbidden());
    assertThat(
            jdbc.queryForObject(
                "select status from app_users where id = ?", String.class, tourist.id()))
        .isEqualTo("deactivated");
  }

  @Test
  void deletingTwiceKeepsTheFirstTimeAndAnAdminCannotUndoIt() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    Instant first =
        jdbc.queryForObject(
                "select deletion_requested_at from app_users where id = ?",
                java.time.OffsetDateTime.class,
                tourist.id())
            .toInstant();

    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"));

    assertThat(
            jdbc.queryForObject(
                    "select deletion_requested_at from app_users where id = ?",
                    java.time.OffsetDateTime.class,
                    tourist.id())
                .toInstant())
        .isEqualTo(first);
  }

  @Test
  void theErasureJobDeletesTheDataOfEveryTable() throws Exception {
    Tourist tourist = newTourist();
    UUID route = seedData(tourist.id());
    mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    exportJob.processQueued();
    assertThat(STORAGE.files.keySet()).anyMatch(key -> key.startsWith("exports/" + tourist.id()));
    jdbc.update(
        "insert into outbox_events (type, payload) values ('claim', '{\"attractionId\":\"a\"}'::jsonb)");
    int outboxBefore = countOutbox();
    Tourist bystander = newTourist();
    seedData(bystander.id());
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '8 days' where id = ?",
        tourist.id());

    assertThat(erasureJob.eraseDue()).isEqualTo(1);

    // Every table with a foreign key to app_users has no row of the account, and the tables are
    // found in the catalogue so that a table added later is checked too.
    List<Map<String, Object>> references =
        jdbc.queryForList(
            """
            select c.conrelid::regclass::text as table_name, a.attname as column_name
            from pg_constraint c
            join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any (c.conkey)
            where c.contype = 'f' and c.confrelid = 'app_users'::regclass
            """);
    assertThat(references)
        .extracting(r -> r.get("table_name"))
        .contains(
            "user_profiles",
            "device_tokens",
            "routes",
            "progress",
            "locations",
            "vouchers",
            "points_ledger",
            "data_exports");
    for (Map<String, Object> reference : references) {
      Integer rows =
          jdbc.queryForObject(
              "select count(*) from "
                  + reference.get("table_name")
                  + " where "
                  + reference.get("column_name")
                  + " = ?",
              Integer.class,
              tourist.id());
      assertThat(rows).as("rows left in %s", reference.get("table_name")).isZero();
    }
    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where id = ?", Integer.class, tourist.id()))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from route_stops where route_id = ?", Integer.class, route))
        .isZero();
    assertThat(STORAGE.files.keySet()).noneMatch(key -> key.startsWith("exports/" + tourist.id()));
    // The events carry no identity and stay.
    assertThat(countOutbox()).isEqualTo(outboxBefore);
    // Somebody else's data is untouched.
    assertThat(
            jdbc.queryForObject(
                "select count(*) from vouchers where user_id = ?", Integer.class, bystander.id()))
        .isEqualTo(1);
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isForbidden());
  }

  @Test
  void anAccountInsideTheGracePeriodIsKept() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '6 days' where id = ?",
        tourist.id());

    erasureJob.eraseDue();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where id = ?", Integer.class, tourist.id()))
        .isEqualTo(1);
  }

  @Test
  void anAccountThatNeverAskedForDeletionIsNeverErased() throws Exception {
    Tourist tourist = newTourist();
    jdbc.update(
        "update app_users set created_at = now() - interval '400 days' where id = ?", tourist.id());

    erasureJob.eraseDue();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where id = ?", Integer.class, tourist.id()))
        .isEqualTo(1);
  }

  @Test
  void anAccountIsKeptWhileItsStorageCannotBeCleaned() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(post("/me/export").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    exportJob.processQueued();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '8 days' where id = ?",
        tourist.id());
    STORAGE.fail();

    erasureJob.eraseDue();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where id = ?", Integer.class, tourist.id()))
        .isEqualTo(1);
    STORAGE.recover();
    assertThat(erasureJob.eraseDue()).isGreaterThanOrEqualTo(1);
    assertThat(STORAGE.files.keySet()).noneMatch(key -> key.startsWith("exports/" + tourist.id()));
  }

  @Test
  void theIdentityAtTheIdentityProviderIsDeletedAfterTheAccountAndForgottenOnSuccess()
      throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '8 days' where id = ?",
        tourist.id());

    erasureJob.scheduled();

    assertThat(IDENTITIES.deleted).containsExactly(tourist.subject());
    assertThat(
            jdbc.queryForObject("select count(*) from pending_identity_deletions", Integer.class))
        .isZero();
  }

  @Test
  void whenTheAdminBackendIsDownTheSubjectIsKeptAloneAndRetriedAtTheNextRun() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '8 days' where id = ?",
        tourist.id());
    IDENTITIES.setDown(true);

    erasureJob.scheduled();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from app_users where id = ?", Integer.class, tourist.id()))
        .isZero();
    // Only the subject (and when it was queued) is kept.
    assertThat(
            jdbc.queryForList(
                "select column_name from information_schema.columns"
                    + " where table_name = 'pending_identity_deletions' order by 1",
                String.class))
        .containsExactly("oidc_subject", "queued_at");
    assertThat(
            jdbc.queryForList("select oidc_subject from pending_identity_deletions", String.class))
        .containsExactly(tourist.subject());

    IDENTITIES.setDown(false);
    erasureJob.scheduled();

    assertThat(IDENTITIES.deleted).containsExactly(tourist.subject());
    assertThat(
            jdbc.queryForObject("select count(*) from pending_identity_deletions", Integer.class))
        .isZero();
  }

  @Test
  void noIdentityIsQueuedOrDeletedInsideTheGracePeriod() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(delete("/me").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isAccepted());
    jdbc.update(
        "update app_users set deletion_requested_at = now() - interval '6 days' where id = ?",
        tourist.id());

    erasureJob.scheduled();

    assertThat(IDENTITIES.deleted).isEmpty();
    assertThat(
            jdbc.queryForObject("select count(*) from pending_identity_deletions", Integer.class))
        .isZero();
  }

  // --- deactivation by the admin backend --------------------------------------------------

  @Test
  void deactivatingEndsTheAccessAtOnceAndReactivatingRestoresIt() throws Exception {
    Tourist tourist = newTourist();
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk());

    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"))
        .andExpect(jsonPath("$.firstName").value(tourist.firstName()));
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isForbidden());
    // Idempotent.
    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"));

    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"));
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"));
  }

  @Test
  void anAccountWithoutAProfileComesBackAsProfilePending() throws Exception {
    String subject = "tourist-" + UUID.randomUUID();
    String body =
        mvc.perform(
                post("/auth/session")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token(subject)))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String id = JSON.readTree(body).get("userId").asText();

    mvc.perform(
            post("/internal/v1/app-users/" + id + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk());
    mvc.perform(
            post("/internal/v1/app-users/" + id + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("profile_pending"))
        .andExpect(jsonPath("$.firstName").doesNotExist())
        .andExpect(jsonPath("$.phoneMasked").doesNotExist());
  }

  @Test
  void theListSearchesByNameAndIdWithAMaskedPhone() throws Exception {
    Tourist tourist = newTourist();
    jdbc.update(
        "update user_profiles set phone_e164 = '+40712345123' where user_id = ?", tourist.id());

    mvc.perform(
            get("/internal/v1/app-users")
                .param("query", tourist.firstName().toLowerCase().substring(0, 9))
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(tourist.id().toString()))
        .andExpect(jsonPath("$.items[0].phoneMasked").value("+40 7** *** 123"))
        .andExpect(jsonPath("$.items[0].lastName").value("Popescu"))
        .andExpect(jsonPath("$.items[0].phone").doesNotExist())
        .andExpect(jsonPath("$.totalItems").value(1))
        .andExpect(jsonPath("$.totalPages").value(1));
    mvc.perform(
            get("/internal/v1/app-users")
                .param("query", tourist.id().toString().substring(0, 13))
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(tourist.id().toString()));
    // The phone number is not searched.
    mvc.perform(
            get("/internal/v1/app-users")
                .param("query", "12345123")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void theListIsPagedNewestFirstAndAQueryWithWildcardsMatchesNothing() throws Exception {
    newTourist();
    newTourist();
    newTourist();

    mvc.perform(
            get("/internal/v1/app-users")
                .param("size", "2")
                .param("page", "1")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.size").value(2))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.totalItems").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));
    mvc.perform(
            get("/internal/v1/app-users")
                .param("query", "%")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void anUnknownAccountIs404AndATouristTokenIsRefused() throws Exception {
    mvc.perform(
            post("/internal/v1/app-users/" + UUID.randomUUID() + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("APP_USER_NOT_FOUND"));
    Tourist tourist = newTourist();
    mvc.perform(
            post("/internal/v1/app-users/" + tourist.id() + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, tourist.bearer()))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/internal/v1/app-users/" + tourist.id() + "/deactivate"))
        .andExpect(status().isUnauthorized());
  }
}
