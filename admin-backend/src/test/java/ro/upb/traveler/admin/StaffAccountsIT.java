package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;

/**
 * The staff endpoints on PostgreSQL 16 with the real SQL, the real staff lookup of the sign-in and
 * a fake authentik: access by role, the rows, the audit rows and what happens to a deactivated
 * account.
 */
@SpringBootTest(properties = "traveler.security.issuer=" + StaffAccountsIT.ISSUER)
@AutoConfigureMockMvc
@Testcontainers
@Import(StaffAccountsIT.FakeAuthentik.class)
class StaffAccountsIT {

  static final String ISSUER = "https://auth.test/application/o/traveler-admin/";
  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @TestConfiguration
  static class FakeAuthentik {
    @Bean
    @Primary
    FakeAuthentikClient fakeAuthentik() {
      return new FakeAuthentikClient();
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private FakeAuthentikClient authentik;

  private UUID adminId;
  private UUID store;

  @BeforeEach
  void setUp() {
    jdbc.update("delete from audit_log");
    jdbc.update("update staff_users set partner_id = null");
    jdbc.update("delete from partners");
    jdbc.update("delete from staff_users");
    authentik.reset();
    store =
        jdbc.queryForObject(
            "insert into partners (store_name, address, location, contact_email) values "
                + "('Cafe', 'Strada 1', ST_SetSRID(ST_MakePoint(25.55, 45.35), 4326)::geography, "
                + "'c@example.ro') returning id",
            UUID.class);
    adminId = insertStaff("traveler-admin-sub", "root@example.ro", "traveler_admin", null);
    insertStaff("city-admin-sub", "city@example.ro", "city_admin", null);
    insertStaff("partner-sub", "shop@example.ro", "partner", store);
  }

  private UUID insertStaff(String subject, String email, String role, UUID partner) {
    return jdbc.queryForObject(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role, partner_id)"
            + " values (?, ?, ?, ?, ?) returning id",
        UUID.class,
        ISSUER,
        subject,
        email,
        role,
        partner);
  }

  private static JwtRequestPostProcessor as(String subject) {
    return jwt().jwt(j -> j.issuer(ISSUER).subject(subject));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsString());
  }

  private List<Map<String, Object>> audit(String action) {
    return jdbc.queryForList(
        "select actor_staff_id, entity_type, entity_id, details::text as details"
            + " from audit_log where action = ?",
        action);
  }

  /** Links the staff row of the partner to a user of the fake authentik. */
  private AuthentikUser linkedShop() {
    AuthentikUser user = authentik.seed("shop@example.ro", "Shop Owner", "traveler-partners");
    jdbc.update(
        "update staff_users set oidc_subject = ? where email = 'shop@example.ro'", user.uuid());
    return user;
  }

  private String shopId() {
    return jdbc.queryForObject(
        "select id::text from staff_users where email = 'shop@example.ro'", String.class);
  }

  @Test
  void onlyTravelerAdministrationMayManageStaff() throws Exception {
    mvc.perform(get("/admin/staff").with(as("city-admin-sub"))).andExpect(status().isForbidden());
    mvc.perform(get("/admin/staff").with(as("partner-sub"))).andExpect(status().isForbidden());
    mvc.perform(post("/admin/staff").with(as("city-admin-sub")).contentType(JSON).content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/admin/staff")).andExpect(status().isUnauthorized());
    mvc.perform(get("/admin/staff").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].email").value("city@example.ro"))
        .andExpect(jsonPath("$.items[1].email").value("root@example.ro"))
        .andExpect(jsonPath("$.items[2].email").value("shop@example.ro"));
    assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
  }

  @Test
  void createStoresTheAccountWithTheAuthentikUuidAndAnAuditRowWithoutTheLink() throws Exception {
    JsonNode created =
        body(
            mvc.perform(
                    post("/admin/staff")
                        .with(as("traveler-admin-sub"))
                        .contentType(JSON)
                        .content(
                            "{\"email\": \"Ana@Example.ro\", \"name\": \"Ana Popescu\", \"role\": \"city_admin\"}"))
                .andExpect(status().isCreated()));
    String id = created.get("account").get("id").asText();

    Map<String, Object> row = jdbc.queryForMap("select * from staff_users where id = ?::uuid", id);
    AuthentikUser user = authentik.user((String) row.get("oidc_subject")).orElseThrow();
    assertThat(row)
        .containsEntry("email", "ana@example.ro")
        .containsEntry("role", "city_admin")
        .containsEntry("status", "active")
        .containsEntry("oidc_issuer", ISSUER);
    assertThat(user.name()).isEqualTo("Ana Popescu");
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-administrators");
    assertThat(created.get("setupLink").asText()).startsWith("https://auth.test/");

    List<Map<String, Object>> rows = audit("staff.create");
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0))
        .containsEntry("actor_staff_id", adminId)
        .containsEntry("entity_type", "staff_user")
        .containsEntry("entity_id", id);
    assertThat(rows.get(0).get("details").toString())
        .contains("ana@example.ro", "city_admin")
        .doesNotContain("flow_token");
  }

  @Test
  void aDuplicateEmailIsRefusedWithoutAnotherAuthentikUser() throws Exception {
    mvc.perform(
            post("/admin/staff")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    "{\"email\": \"shop@example.ro\", \"name\": \"Shop\", \"role\": \"partner\", \"partnerId\": \""
                        + store
                        + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void roleChangeStatusChangeAndSetupLinkWriteOneAuditRowEach() throws Exception {
    AuthentikUser user = linkedShop();
    String id = shopId();
    String base = "/admin/staff/" + id;

    mvc.perform(
            put(base + "/role")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"role\": \"city_admin\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("city_admin"))
        .andExpect(jsonPath("$.name").value("Shop Owner"));
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-administrators");
    // A role without a store clears the store.
    assertThat(
            jdbc.queryForObject(
                "select partner_id from staff_users where id = ?::uuid", UUID.class, id))
        .isNull();
    assertThat(audit("staff.role")).hasSize(1);
    assertThat(audit("staff.role").get(0).get("details").toString())
        .contains("partner", "city_admin");

    mvc.perform(post(base + "/setup-link").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.setupLink").exists());
    assertThat(audit("staff.setup-link")).hasSize(1);

    mvc.perform(
            put(base + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isOk());
    assertThat(authentik.user(user.uuid()).orElseThrow().active()).isFalse();
    assertThat(audit("staff.status")).hasSize(1);
    assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(3);
  }

  @Test
  void partnerAccountsOfAStoreChangeBetweenThePartnerRolesAndKeepTheStore() throws Exception {
    AuthentikUser user = linkedShop();
    String base = "/admin/staff/" + shopId();

    mvc.perform(
            put(base + "/role")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"role\": \"partner_admin\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("partner_admin"))
        .andExpect(jsonPath("$.partnerId").value(store.toString()))
        .andExpect(jsonPath("$.storeName").value("Cafe"))
        .andExpect(jsonPath("$.twoFactorRequired").value(true));
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-partner-admins");
    assertThat(
            jdbc.queryForObject(
                "select partner_id from staff_users where email = 'shop@example.ro'", UUID.class))
        .isEqualTo(store);
    // The new role is effective on the next request: this account now manages rewards.
    mvc.perform(get("/admin/my-store/rewards").with(as("partner-sub"))).andExpect(status().isOk());

    mvc.perform(
            put(base + "/role")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"role\": \"partner\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.partnerId").value(store.toString()));
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-partners");
    mvc.perform(get("/admin/my-store/rewards").with(as(user.uuid())))
        .andExpect(status().isForbidden());
  }

  @Test
  void aPartnerRoleNeedsAStoreAndOtherRolesCannotHaveOne() throws Exception {
    mvc.perform(
            post("/admin/staff")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    "{\"email\": \"n@example.ro\", \"name\": \"N\", \"role\": \"partner_admin\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/admin/staff")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    "{\"email\": \"n@example.ro\", \"name\": \"N\", \"role\": \"city_admin\","
                        + " \"partnerId\": \""
                        + store
                        + "\"}"))
        .andExpect(status().isBadRequest());
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void aDeactivatedStaffMemberLosesAccessOnTheNextRequest() throws Exception {
    mvc.perform(get("/admin/me").with(as("partner-sub"))).andExpect(status().isOk());
    linkedShop();

    mvc.perform(
            put("/admin/staff/" + shopId() + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isOk());

    mvc.perform(get("/admin/me").with(as("partner-sub"))).andExpect(status().isForbidden());
  }

  @Test
  void youCannotDeactivateYourselfOrChangeYourOwnRole() throws Exception {
    mvc.perform(
            put("/admin/staff/" + adminId + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SELF_CHANGE"));
    mvc.perform(
            put("/admin/staff/" + adminId + "/role")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"role\": \"partner\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SELF_CHANGE"));
    assertThat(
            jdbc.queryForObject("select role from staff_users where id = ?", String.class, adminId))
        .isEqualTo("traveler_admin");
  }

  @Test
  void whenAuthentikIsDownTheListStillAnswersWithoutNames() throws Exception {
    authentik.setDown(true);

    mvc.perform(get("/admin/staff").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.items[0].name").doesNotExist());
    mvc.perform(
            post("/admin/staff")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    "{\"email\": \"n@example.ro\", \"name\": \"N\", \"role\": \"partner\","
                        + " \"partnerId\": \""
                        + store
                        + "\"}"))
        .andExpect(status().isBadGateway());
    assertThat(jdbc.queryForObject("select count(*) from staff_users", Long.class)).isEqualTo(3);
  }
}
