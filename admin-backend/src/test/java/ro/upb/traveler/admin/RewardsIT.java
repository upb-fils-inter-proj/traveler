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
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.ServiceTokens;

/**
 * Partners, rewards, removals and the internal rewards API on PostgreSQL 16 with the real SQL, the
 * real sign-in lookup and a fake authentik: onboarding a store with its first partner admin, more
 * accounts for the same store, the rewards of a store (created, changed and deactivated by its
 * partner admins only), versions, audit rows, ownership and what the tourist backend would read.
 */
@SpringBootTest(properties = "traveler.security.issuer=" + RewardsIT.ISSUER)
@AutoConfigureMockMvc
@Testcontainers
@Import(RewardsIT.FakeAuthentik.class)
class RewardsIT {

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

  @BeforeEach
  void setUp() {
    jdbc.update("delete from redemptions_log");
    jdbc.update("delete from reward_assignments");
    jdbc.update("delete from rewards");
    jdbc.update("delete from audit_log");
    // Stores and staff point at each other (partner_id, created_by): break the first link.
    jdbc.update("update staff_users set partner_id = null");
    jdbc.update("delete from partners");
    jdbc.update("delete from staff_users");
    authentik.reset();
    insertStaff("traveler-admin-sub", "root@example.ro", "traveler_admin");
    insertStaff("city-admin-sub", "city@example.ro", "city_admin");
  }

  private UUID insertStaff(String subject, String email, String role) {
    return jdbc.queryForObject(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role)"
            + " values (?, ?, ?, ?) returning id",
        UUID.class,
        ISSUER,
        subject,
        email,
        role);
  }

  private static JwtRequestPostProcessor as(String subject) {
    return jwt().jwt(j -> j.issuer(ISSUER).subject(subject));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return json.readTree(result.andReturn().getResponse().getContentAsString());
  }

  /** A store onboarded with its first partner admin: the store id and the sign-in subject. */
  private record Store(String id, String adminSubject) {}

  private Store onboard(String storeName, String email) throws Exception {
    JsonNode created =
        body(
            mvc.perform(
                    post("/admin/partners")
                        .with(as("traveler-admin-sub"))
                        .contentType(JSON)
                        .content(
                            """
                            {"storeName": "%s", "address": "Strada 1, Brasov",
                             "location": {"lat": 45.64, "lon": 25.59},
                             "newAccount": {"email": "%s", "name": "Owner"}}
                            """
                                .formatted(storeName, email)))
                .andExpect(status().isCreated()));
    String subject =
        jdbc.queryForObject(
            "select oidc_subject from staff_users where id = ?::uuid",
            String.class,
            created.get("partner").get("staff").get(0).get("id").asText());
    return new Store(created.get("partner").get("id").asText(), subject);
  }

  /** Another account of the store, created by Traveler Administration; returns its subject. */
  private String addAccount(Store store, String email, String role) throws Exception {
    mvc.perform(
            post("/admin/staff")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    """
                    {"email": "%s", "name": "Staff", "role": "%s", "partnerId": "%s"}
                    """
                        .formatted(email, role, store.id())))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.account.partnerId").value(store.id()));
    return jdbc.queryForObject(
        "select oidc_subject from staff_users where email = ?", String.class, email);
  }

  private String createReward(Store store, String title) throws Exception {
    JsonNode created =
        body(
            mvc.perform(
                    post("/admin/my-store/rewards")
                        .with(as(store.adminSubject()))
                        .contentType(JSON)
                        .content(
                            """
                            {"title": "%s", "description": "A reward", "pointCost": 150,
                             "voucherValidDays": 30}
                            """
                                .formatted(title)))
                .andExpect(status().isCreated()));
    return created.get("rewardId").asText();
  }

  private JsonNode internal(String since) throws Exception {
    var request = get("/internal/v1/rewards").with(ServiceTokens.touristBackend());
    if (since != null) {
      request = request.param("since", since);
    }
    return body(mvc.perform(request).andExpect(status().isOk()));
  }

  private JsonNode internalReward(String id) throws Exception {
    for (JsonNode reward : internal(null).get("rewards")) {
      if (reward.get("id").asText().equals(id)) {
        return reward;
      }
    }
    throw new AssertionError("reward " + id + " is not in the internal API");
  }

  private List<Map<String, Object>> audit(String action) {
    return jdbc.queryForList(
        "select actor_staff_id, entity_type, entity_id, details::text as details"
            + " from audit_log where action = ?",
        action);
  }

  @Test
  void aNewStoreHasItsFirstPartnerAdminWhoCanSignInAtOnceAndSeesOnlyItsStore() throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    Store b = onboard("Cafe B", "b@example.ro");

    mvc.perform(get("/admin/my-store").with(as(a.adminSubject())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(a.id()))
        .andExpect(jsonPath("$.storeName").value("Cafe A"))
        .andExpect(jsonPath("$.location.lat").value(45.64))
        .andExpect(jsonPath("$.location.lon").value(25.59))
        .andExpect(jsonPath("$.staff[0].email").value("a@example.ro"))
        .andExpect(jsonPath("$.staff[0].role").value("partner_admin"));
    mvc.perform(get("/admin/my-store").with(as(b.adminSubject())))
        .andExpect(jsonPath("$.id").value(b.id()));
    mvc.perform(get("/admin/partners").with(as(a.adminSubject())))
        .andExpect(status().isForbidden());
    mvc.perform(get("/admin/rewards").with(as(a.adminSubject()))).andExpect(status().isForbidden());
    mvc.perform(get("/admin/my-store").with(as("traveler-admin-sub")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/admin/my-store").with(as("city-admin-sub")))
        .andExpect(status().isForbidden());

    assertThat(audit("partner.create")).hasSize(2);
    assertThat(audit("partner.create").get(0).get("details").toString())
        .doesNotContain("flow_token");
    assertThat(
            jdbc.queryForObject(
                "select role from staff_users where partner_id = ?::uuid", String.class, a.id()))
        .isEqualTo("partner_admin");
  }

  @Test
  void aStoreHasSeveralAccountsAndEachRoleDoesOnlyItsOwnWork() throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    String secondAdmin = addAccount(a, "a2@example.ro", "partner_admin");
    String partner = addAccount(a, "clerk@example.ro", "partner");
    String id = createReward(a, "Free coffee");

    assertThat(
            jdbc.queryForObject(
                "select count(*) from staff_users where partner_id = ?::uuid",
                Integer.class,
                a.id()))
        .isEqualTo(3);
    // Every account sees the store; the partner admins see the rewards, the partner does not.
    for (String who : List.of(a.adminSubject(), secondAdmin, partner)) {
      mvc.perform(get("/admin/my-store").with(as(who)))
          .andExpect(jsonPath("$.id").value(a.id()))
          .andExpect(jsonPath("$.staff.length()").value(3));
      mvc.perform(get("/admin/my-store/statistics").with(as(who))).andExpect(status().isOk());
    }
    mvc.perform(get("/admin/my-store/rewards").with(as(secondAdmin)))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].rewardId").value(id));
    mvc.perform(get("/admin/my-store/rewards").with(as(partner))).andExpect(status().isForbidden());
    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(partner))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isForbidden());
    // The second admin edits the reward the first one created.
    mvc.perform(
            put("/admin/my-store/rewards/" + id)
                .with(as(secondAdmin))
                .contentType(JSON)
                .content(
                    """
                    {"title": "Free coffee", "description": "A reward", "pointCost": 175,
                     "voucherValidDays": 30}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pointCost").value(175));

    // Traveler Administration lists the accounts with their store.
    mvc.perform(get("/admin/staff").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.email == 'clerk@example.ro')].storeName").value("Cafe A"))
        .andExpect(
            jsonPath("$.items[?(@.email == 'clerk@example.ro')].twoFactorRequired").value(false))
        .andExpect(
            jsonPath("$.items[?(@.email == 'a2@example.ro')].twoFactorRequired").value(true));
  }

  @Test
  void aRewardOfAPartnerAdminShowsInTheInternalApiAtOnceAndEveryChangeRaisesTheVersion()
      throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    Store b = onboard("Cafe B", "b@example.ro");
    long before = internal(null).get("version").asLong();

    String id = createReward(a, "Free coffee");

    JsonNode reward = internalReward(id);
    long created = reward.get("version").asLong();
    assertThat(created).isGreaterThan(before);
    assertThat(internal(null).get("version").asLong()).isEqualTo(created);
    assertThat(reward.get("status").asText()).isEqualTo("active");
    assertThat(reward.get("title").asText()).isEqualTo("Free coffee");
    assertThat(reward.get("pointCost").asInt()).isEqualTo(150);
    assertThat(reward.get("voucherValidDays").asInt()).isEqualTo(30);
    // Exactly one location: the store of the partner admin, never another store.
    assertThat(reward.get("locations")).hasSize(1);
    assertThat(reward.get("locations").get(0).get("partnerId").asText()).isEqualTo(a.id());
    assertThat(reward.get("locations").get(0).get("name").asText()).isEqualTo("Cafe A");
    assertThat(reward.get("locations").get(0).get("address").asText())
        .isEqualTo("Strada 1, Brasov");
    assertThat(reward.get("locations").get(0).get("location").get("lat").asDouble())
        .isEqualTo(45.64);
    assertThat(internal(String.valueOf(created)).get("rewards")).isEmpty();
    assertThat(audit("reward.create")).hasSize(1);

    mvc.perform(
            put("/admin/my-store/rewards/" + id)
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content(
                    """
                    {"title": "Free coffee", "description": "A reward", "pointCost": 200,
                     "voucherValidDays": 30}
                    """))
        .andExpect(status().isOk());
    long updated = internalReward(id).get("version").asLong();
    assertThat(updated).isGreaterThan(created);
    assertThat(internal(String.valueOf(created)).get("rewards")).hasSize(1);
    assertThat(audit("reward.update")).hasSize(1);

    mvc.perform(
            put("/admin/partners/" + a.id())
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    """
                    {"storeName": "Cafe A Nou", "address": "Strada 2", "contactEmail": "a@example.ro",
                     "location": {"lat": 45.7, "lon": 25.7}}
                    """))
        .andExpect(status().isOk());
    JsonNode afterStore = internalReward(id);
    assertThat(afterStore.get("version").asLong()).isGreaterThan(updated);
    assertThat(afterStore.get("locations").get(0).get("name").asText()).isEqualTo("Cafe A Nou");
    assertThat(afterStore.get("locations").get(0).get("location").get("lon").asDouble())
        .isEqualTo(25.7);
    assertThat(audit("partner.update")).hasSize(1);

    // The other store's reward is not affected by changes of Cafe A.
    String other = createReward(b, "Tea");
    mvc.perform(
            put("/admin/partners/" + a.id() + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isOk());
    assertThat(internalReward(id).get("locations")).isEmpty();
    assertThat(internalReward(other).get("locations")).hasSize(1);
  }

  @Test
  void deactivatingARewardKeepsItInTheInternalApiWithItsStatusAndTheReasonInTheHistory()
      throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    String id = createReward(a, "Free coffee");
    long created = internalReward(id).get("version").asLong();

    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content("{\"reason\": \"short\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewardStatus").value("deactivated"))
        .andExpect(jsonPath("$.assignmentStatus").value("removed"));

    JsonNode reward = internalReward(id);
    assertThat(reward.get("status").asText()).isEqualTo("deactivated");
    assertThat(reward.get("locations")).isEmpty();
    assertThat(reward.get("version").asLong()).isGreaterThan(created);
    assertThat(internal(null).toString()).doesNotContain("machine");

    mvc.perform(get("/admin/reward-removals").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.items[0].storeName").value("Cafe A"))
        .andExpect(jsonPath("$.items[0].reason").value("The machine is broken"))
        .andExpect(jsonPath("$.items[0].removedBy.email").value("a@example.ro"))
        .andExpect(jsonPath("$.items[0].removedBy.role").value("partner_admin"))
        .andExpect(jsonPath("$.items[0].removedAt").exists());
    List<Map<String, Object>> rows = audit("reward.deactivate");
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0)).containsEntry("entity_type", "reward").containsEntry("entity_id", id);
    assertThat(rows.get(0).get("details").toString())
        .contains("The machine is broken", "partner_admin");

    // Read only for Traveler Administration, with the store and the reason.
    mvc.perform(
            get("/admin/rewards")
                .param("includeDeactivated", "true")
                .with(as("traveler-admin-sub")))
        .andExpect(jsonPath("$.items[0].storeName").value("Cafe A"))
        .andExpect(jsonPath("$.items[0].status").value("deactivated"))
        .andExpect(jsonPath("$.items[0].removalReason").value("The machine is broken"));
    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_DEACTIVATED"));
  }

  @Test
  void travelerAdministrationCannotWriteRewardsAndAPartnerAdminCannotReachAnotherStore()
      throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    Store b = onboard("Cafe B", "b@example.ro");
    String onlyAtB = createReward(b, "Only at B");

    // Traveler Administration: no write endpoint at all.
    mvc.perform(
            post("/admin/rewards")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(
                    """
                    {"title": "X", "description": "D", "pointCost": 5, "voucherValidDays": 5}
                    """))
        .andExpect(status().isForbidden());
    mvc.perform(
            put("/admin/rewards/" + onlyAtB)
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            put("/admin/rewards/" + onlyAtB + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{}"))
        .andExpect(status().isForbidden());

    // A partner admin of another store: 404 on the reward of Cafe B.
    mvc.perform(
            post("/admin/my-store/rewards/" + onlyAtB + "/removal")
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            put("/admin/my-store/rewards/" + onlyAtB)
                .with(as(a.adminSubject()))
                .contentType(JSON)
                .content(
                    """
                    {"title": "Hacked", "description": "D", "pointCost": 5, "voucherValidDays": 5}
                    """))
        .andExpect(status().isNotFound());
    mvc.perform(get("/admin/my-store/rewards").with(as(a.adminSubject())))
        .andExpect(jsonPath("$.items.length()").value(0));
    assertThat(
            jdbc.queryForObject(
                "select status from reward_assignments where reward_id = ?::uuid",
                String.class,
                onlyAtB))
        .isEqualTo("active");
    assertThat(
            jdbc.queryForObject(
                "select title from rewards where id = ?::uuid", String.class, onlyAtB))
        .isEqualTo("Only at B");
  }

  @Test
  void theDatabaseRejectsARemovalWithAShortReason() throws Exception {
    Store a = onboard("Cafe A", "a@example.ro");
    String id = createReward(a, "Free coffee");

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            jdbc.update(
                "update reward_assignments set status = 'removed', removal_reason = 'short'"
                    + " where reward_id = ?::uuid",
                id))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }
}
