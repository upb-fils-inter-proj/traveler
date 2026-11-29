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
 * real sign-in lookup and a fake authentik: onboarding, the partner's first login, versions, audit
 * rows, ownership and what the tourist backend would read.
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
    jdbc.update("delete from partners");
    jdbc.update("delete from audit_log");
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

  /** Onboards a store with a new partner account; returns {partnerId, authentikSubject}. */
  private String[] onboard(String storeName, String email) throws Exception {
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
            created.get("partner").get("staffUserId").asText());
    return new String[] {created.get("partner").get("id").asText(), subject};
  }

  private String createReward(String title, String... partnerIds) throws Exception {
    String ids =
        String.join(",", java.util.Arrays.stream(partnerIds).map(p -> "\"" + p + "\"").toList());
    JsonNode created =
        body(
            mvc.perform(
                    post("/admin/rewards")
                        .with(as("traveler-admin-sub"))
                        .contentType(JSON)
                        .content(
                            """
                            {"title": "%s", "description": "A reward", "pointCost": 150,
                             "voucherValidDays": 30, "partnerIds": [%s]}
                            """
                                .formatted(title, ids)))
                .andExpect(status().isCreated()));
    return created.get("id").asText();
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
  void aNewPartnerCanSignInAtOnceAndSeesOnlyItsStore() throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String[] b = onboard("Cafe B", "b@example.ro");

    mvc.perform(get("/admin/my-store").with(as(a[1])))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(a[0]))
        .andExpect(jsonPath("$.storeName").value("Cafe A"))
        .andExpect(jsonPath("$.location.lat").value(45.64))
        .andExpect(jsonPath("$.location.lon").value(25.59));
    mvc.perform(get("/admin/my-store").with(as(b[1]))).andExpect(jsonPath("$.id").value(b[0]));
    mvc.perform(get("/admin/partners").with(as(a[1]))).andExpect(status().isForbidden());
    mvc.perform(get("/admin/rewards").with(as(a[1]))).andExpect(status().isForbidden());
    mvc.perform(get("/admin/my-store").with(as("traveler-admin-sub")))
        .andExpect(status().isForbidden());
    mvc.perform(get("/admin/my-store").with(as("city-admin-sub")))
        .andExpect(status().isForbidden());

    assertThat(audit("partner.create")).hasSize(2);
    assertThat(audit("partner.create").get(0).get("details").toString())
        .doesNotContain("flow_token");
    assertThat(
            jdbc.queryForObject(
                "select role from staff_users where id = (select staff_user_id from partners where id = ?::uuid)",
                String.class,
                a[0]))
        .isEqualTo("partner");
  }

  @Test
  void aStoreCanBeAttachedToAnExistingPartnerAccountButOnlyOnce() throws Exception {
    UUID shop = insertStaff("shop-sub", "shop@example.ro", "partner");
    String request =
        """
        {"storeName": "Cafe", "address": "Strada 1", "location": {"lat": 45.6, "lon": 25.6},
         "contactEmail": "store@example.ro", "staffUserId": "%s"}
        """
            .formatted(shop);

    mvc.perform(
            post("/admin/partners")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(request))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.setupLink").doesNotExist());
    mvc.perform(
            post("/admin/partners")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content(request))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_EXISTS"));
    mvc.perform(get("/admin/my-store").with(as("shop-sub")))
        .andExpect(jsonPath("$.contactEmail").value("store@example.ro"));
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void aRewardOfferedAtStoresShowsInTheInternalApiAndEveryChangeRaisesTheVersion()
      throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String[] b = onboard("Cafe B", "b@example.ro");
    long before = internal(null).get("version").asLong();

    String id = createReward("Free coffee", a[0], b[0]);

    JsonNode reward = internalReward(id);
    long created = reward.get("version").asLong();
    assertThat(created).isGreaterThan(before);
    assertThat(internal(null).get("version").asLong()).isEqualTo(created);
    assertThat(reward.get("status").asText()).isEqualTo("active");
    assertThat(reward.get("title").asText()).isEqualTo("Free coffee");
    assertThat(reward.get("pointCost").asInt()).isEqualTo(150);
    assertThat(reward.get("voucherValidDays").asInt()).isEqualTo(30);
    assertThat(reward.get("locations")).hasSize(2);
    assertThat(reward.get("locations").get(0).get("name").asText()).isEqualTo("Cafe A");
    assertThat(reward.get("locations").get(0).get("address").asText())
        .isEqualTo("Strada 1, Brasov");
    assertThat(reward.get("locations").get(0).get("location").get("lat").asDouble())
        .isEqualTo(45.64);
    assertThat(internal(String.valueOf(created)).get("rewards")).isEmpty();
    assertThat(audit("reward.create")).hasSize(1);

    mvc.perform(
            put("/admin/rewards/" + id)
                .with(as("traveler-admin-sub"))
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
            put("/admin/partners/" + a[0])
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

    mvc.perform(
            put("/admin/partners/" + b[0] + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isOk());
    assertThat(internalReward(id).get("locations")).hasSize(1);
  }

  @Test
  void deactivatingARewardKeepsItInTheInternalApiWithItsStatus() throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String id = createReward("Free coffee", a[0]);
    long created = internalReward(id).get("version").asLong();

    mvc.perform(
            put("/admin/rewards/" + id + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"));

    JsonNode reward = internalReward(id);
    assertThat(reward.get("status").asText()).isEqualTo("deactivated");
    assertThat(reward.get("version").asLong()).isGreaterThan(created);
    assertThat(audit("reward.status")).hasSize(1);
    mvc.perform(
            put("/admin/rewards/" + id + "/status")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"status\": \"active\"}"))
        .andExpect(status().isOk());
    assertThat(internalReward(id).get("status").asText()).isEqualTo("active");
  }

  @Test
  void aPartnerRemovesARewardFromItsStoreAndTravelerAdministrationSeesTheReason() throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String[] b = onboard("Cafe B", "b@example.ro");
    String id = createReward("Free coffee", a[0], b[0]);
    long created = internalReward(id).get("version").asLong();

    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a[1]))
                .contentType(JSON)
                .content("{\"reason\": \"short\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a[1]))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignmentStatus").value("removed"));

    JsonNode reward = internalReward(id);
    assertThat(reward.get("version").asLong()).isGreaterThan(created);
    assertThat(reward.get("locations")).hasSize(1);
    assertThat(reward.get("locations").get(0).get("name").asText()).isEqualTo("Cafe B");
    assertThat(reward.get("status").asText()).isEqualTo("active");
    assertThat(internal(null).toString()).doesNotContain("machine");

    mvc.perform(get("/admin/reward-removals").with(as("traveler-admin-sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.items[0].storeName").value("Cafe A"))
        .andExpect(jsonPath("$.items[0].reason").value("The machine is broken"))
        .andExpect(jsonPath("$.items[0].removedBy.email").value("a@example.ro"))
        .andExpect(jsonPath("$.items[0].removedBy.role").value("partner"))
        .andExpect(jsonPath("$.items[0].removedAt").exists());
    List<Map<String, Object>> rows = audit("reward.assignment-removed");
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0)).containsEntry("entity_type", "reward").containsEntry("entity_id", id);
    assertThat(rows.get(0).get("details").toString()).contains("The machine is broken", "partner");

    mvc.perform(get("/admin/my-store/rewards").with(as(b[1])))
        .andExpect(jsonPath("$.items[0].assignmentStatus").value("active"));
    mvc.perform(
            post("/admin/my-store/rewards/" + id + "/removal")
                .with(as(a[1]))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_REMOVED"));

    // Traveler Administration can give the reward to the store again.
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments")
                .with(as("traveler-admin-sub"))
                .contentType(JSON)
                .content("{\"partnerIds\": [\"" + a[0] + "\"]}"))
        .andExpect(status().isOk());
    assertThat(internalReward(id).get("locations")).hasSize(2);
    mvc.perform(get("/admin/reward-removals").with(as("traveler-admin-sub")))
        .andExpect(jsonPath("$.items.length()").value(0));
  }

  @Test
  void aPartnerCannotReachARewardOfAnotherStore() throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String[] b = onboard("Cafe B", "b@example.ro");
    String onlyAtB = createReward("Only at B", b[0]);

    mvc.perform(
            post("/admin/my-store/rewards/" + onlyAtB + "/removal")
                .with(as(a[1]))
                .contentType(JSON)
                .content("{\"reason\": \"The machine is broken\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/admin/my-store/rewards").with(as(a[1])))
        .andExpect(jsonPath("$.items.length()").value(0));
    assertThat(
            jdbc.queryForObject(
                "select status from reward_assignments where reward_id = ?::uuid",
                String.class,
                onlyAtB))
        .isEqualTo("active");
  }

  @Test
  void theDatabaseRejectsARemovalWithAShortReason() throws Exception {
    String[] a = onboard("Cafe A", "a@example.ro");
    String id = createReward("Free coffee", a[0]);

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            jdbc.update(
                "update reward_assignments set status = 'removed', removal_reason = 'short'"
                    + " where reward_id = ?::uuid",
                id))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }
}
