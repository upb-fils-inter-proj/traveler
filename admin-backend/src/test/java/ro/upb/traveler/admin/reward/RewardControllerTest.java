package ro.upb.traveler.admin.reward;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdminB;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;

@WebMvcTest(controllers = {RewardController.class, MyStoreController.class})
@Import({
  SecurityConfig.class,
  RewardService.class,
  PartnerService.class,
  StaffAccountService.class,
  AdminTestBeans.class
})
class RewardControllerTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String REASON = "{\"reason\": \"The machine is broken\"}";
  private static final String BODY =
      """
      {"title": "Free coffee", "description": "One coffee", "pointCost": 150,
       "voucherValidDays": 30, "availableFrom": "2026-12-14T00:00:00Z"}
      """;

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryAuditLog audit;
  @Autowired private InMemoryStaffAccountRepository accounts;

  private Partner mine;
  private Partner other;

  @BeforeEach
  void reset() {
    store.reset();
    audit.reset();
    accounts.reset();
    accounts.add(
        new StaffAccount(
            InMemoryStaffRepository.PARTNER_ADMIN.id(),
            InMemoryStaffRepository.ISSUER,
            "partner-admin-subject",
            InMemoryStaffRepository.PARTNER_ADMIN.email(),
            "partner_admin",
            "active",
            InMemoryStaffRepository.STORE_A,
            java.time.Instant.parse("2026-12-01T10:00:00Z"),
            null));
    mine = store.addPartner(InMemoryStaffRepository.STORE_A, "Cafe Mine");
    other = store.addPartner(InMemoryStaffRepository.STORE_B, "Cafe Other");
  }

  /** Creates a reward through the endpoint as the partner admin of store A; returns its id. */
  private String create(String title) throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "%s", "description": "A reward", "pointCost": 150,
                     "voucherValidDays": 30}
                    """
                        .formatted(title)))
        .andExpect(status().isCreated());
    return store.rewardRepository.findAll(true).stream()
        .map(s -> s.reward())
        .filter(r -> r.title().equals(title))
        .findFirst()
        .orElseThrow()
        .id()
        .toString();
  }

  // ---- Traveler Administration: read only ----

  @Test
  void travelerAdministrationHasNoWriteEndpointForRewards() throws Exception {
    String id = create("Coffee");
    UUID someId = UUID.fromString(id);

    for (var request :
        List.of(
            post("/admin/rewards"),
            put("/admin/rewards/" + id),
            patch("/admin/rewards/" + id),
            delete("/admin/rewards/" + id),
            put("/admin/rewards/" + id + "/status"),
            post("/admin/rewards/" + id + "/assignments"),
            post("/admin/rewards/" + id + "/assignments/" + mine.id() + "/removal"))) {
      mvc.perform(
              request
                  .with(travelerAdmin())
                  .contentType(JSON)
                  .content(
                      "{\"title\": \"X\", \"description\": \"D\", \"pointCost\": 5,"
                          + " \"voucherValidDays\": 5, \"reason\": \"The machine is broken\"}"))
          .andExpect(status().isForbidden());
    }
    // The role that does the work cannot use the old endpoints either.
    mvc.perform(post("/admin/rewards").with(partnerAdmin()).contentType(JSON).content(BODY))
        .andExpect(status().isForbidden());

    assertThat(store.rewardRepository.findAll(true)).hasSize(1);
    assertThat(store.rewardRepository.findById(someId).orElseThrow().title()).isEqualTo("Coffee");
    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .containsExactly("reward.create");
  }

  @Test
  void onlyTravelerAdministrationReadsAllRewardsAndTheRemovals() throws Exception {
    String id = create("Coffee");
    mvc.perform(get("/admin/rewards")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), partnerAdmin(), cityAdmin())) {
      mvc.perform(get("/admin/rewards").with(who)).andExpect(status().isForbidden());
      mvc.perform(get("/admin/rewards/" + id).with(who)).andExpect(status().isForbidden());
      mvc.perform(get("/admin/reward-removals").with(who)).andExpect(status().isForbidden());
    }
    mvc.perform(get("/admin/rewards").with(travelerAdmin())).andExpect(status().isOk());
    mvc.perform(get("/admin/reward-removals").with(travelerAdmin())).andExpect(status().isOk());
  }

  @Test
  void travelerAdministrationSeesEveryRewardWithItsStore() throws Exception {
    String coffee = create("Coffee");
    mvc.perform(
            post("/admin/my-store/rewards").with(partnerAdminB()).contentType(JSON).content(BODY))
        .andExpect(status().isCreated());

    mvc.perform(get("/admin/rewards").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(
            jsonPath("$.items[*].storeName").value(containsInAnyOrder("Cafe Mine", "Cafe Other")))
        .andExpect(
            jsonPath("$.items[?(@.id == '" + coffee + "')].partnerId")
                .value(org.hamcrest.Matchers.contains(mine.id().toString())))
        .andExpect(jsonPath("$.items[0].assignments").doesNotExist());
    mvc.perform(get("/admin/rewards/" + coffee).with(travelerAdmin()))
        .andExpect(jsonPath("$.title").value("Coffee"))
        .andExpect(jsonPath("$.storeName").value("Cafe Mine"))
        .andExpect(jsonPath("$.status").value("active"))
        .andExpect(jsonPath("$.removalReason").value(nullValue()));
    mvc.perform(get("/admin/rewards/" + UUID.randomUUID()).with(travelerAdmin()))
        .andExpect(status().isNotFound());
  }

  // ---- the partner admin of a store ----

  @Test
  void onlyPartnerAdminsUseTheRewardEndpointsOfMyStore() throws Exception {
    String id = create("Coffee");
    mvc.perform(get("/admin/my-store/rewards")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), cityAdmin(), travelerAdmin())) {
      mvc.perform(get("/admin/my-store/rewards").with(who)).andExpect(status().isForbidden());
      mvc.perform(post("/admin/my-store/rewards").with(who).contentType(JSON).content(BODY))
          .andExpect(status().isForbidden());
      mvc.perform(put("/admin/my-store/rewards/" + id).with(who).contentType(JSON).content(BODY))
          .andExpect(status().isForbidden());
      mvc.perform(
              post("/admin/my-store/rewards/" + id + "/removal")
                  .with(who)
                  .contentType(JSON)
                  .content(REASON))
          .andExpect(status().isForbidden());
    }
    assertThat(store.rewardRepository.findAll(true)).hasSize(1);
    assertThat(store.rewardRepository.findById(UUID.fromString(id)).orElseThrow().active())
        .isTrue();
  }

  @Test
  void bothPartnerRolesSeeTheirStoreButOtherRolesDoNot() throws Exception {
    mvc.perform(get("/admin/my-store")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), partnerAdmin())) {
      mvc.perform(get("/admin/my-store").with(who))
          .andExpect(jsonPath("$.id").value(mine.id().toString()))
          .andExpect(jsonPath("$.storeName").value("Cafe Mine"));
    }
    for (RequestPostProcessor who : List.of(cityAdmin(), travelerAdmin())) {
      mvc.perform(get("/admin/my-store").with(who)).andExpect(status().isForbidden());
    }
  }

  @Test
  void createAnswers201WithTheRewardOfTheOwnStoreAndALocation() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards").with(partnerAdmin()).contentType(JSON).content(BODY))
        .andExpect(status().isCreated())
        .andExpect(
            header()
                .string(
                    "Location",
                    endsWith(
                        "/admin/my-store/rewards/"
                            + store.rewardRepository.findAll(true).get(0).reward().id())))
        .andExpect(jsonPath("$.title").value("Free coffee"))
        .andExpect(jsonPath("$.rewardStatus").value("active"))
        .andExpect(jsonPath("$.assignmentStatus").value("active"))
        .andExpect(jsonPath("$.pointCost").value(150))
        .andExpect(jsonPath("$.voucherValidDays").value(30))
        .andExpect(jsonPath("$.availableFrom").value("2026-12-14T00:00:00Z"));

    Reward created = store.rewardRepository.findAll(true).get(0).reward();
    assertThat(created.partnerId()).isEqualTo(mine.id());
    assertThat(audit.last().action()).isEqualTo("reward.create");
    assertThat(audit.last().actorStaffId()).isEqualTo(InMemoryStaffRepository.PARTNER_ADMIN.id());
    // It is in the next answer of the internal API, with exactly one location: the own store.
    var changed = store.rewardRepository.findChangedSince(0);
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).locations())
        .extracting(RewardLocation::partnerId)
        .containsExactly(mine.id());
  }

  @Test
  void aStoreIdInTheBodyOrTheQueryIsIgnored() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards")
                .param("partnerId", other.id().toString())
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    "{\"title\": \"X\", \"description\": \"D\", \"pointCost\": 5,"
                        + " \"voucherValidDays\": 5, \"partnerId\": \""
                        + other.id()
                        + "\"}"))
        .andExpect(status().isCreated());

    assertThat(store.rewardRepository.findAll(true).get(0).reward().partnerId())
        .isEqualTo(mine.id());
  }

  @Test
  void invalidInputListsTheInvalidFields() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": " ", "description": "", "pointCost": 0, "voucherValidDays": 4000}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(
            jsonPath("$.errors[*].field")
                .value(
                    containsInAnyOrder("title", "description", "pointCost", "voucherValidDays")));
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "X", "description": "D", "pointCost": 5, "voucherValidDays": 5,
                     "availableFrom": "2026-12-20T00:00:00Z", "availableUntil": "2026-12-10T00:00:00Z"}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("availableUntil"));
    assertThat(store.rewardRepository.findAll(true)).isEmpty();
  }

  @Test
  void aPartnerAdminEditsItsOwnReward() throws Exception {
    String id = create("Coffee");

    mvc.perform(
            put("/admin/my-store/rewards/" + id)
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "Big coffee", "description": "A reward", "pointCost": 200,
                     "voucherValidDays": 45}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("Big coffee"))
        .andExpect(jsonPath("$.pointCost").value(200))
        .andExpect(jsonPath("$.voucherValidDays").value(45));
    assertThat(audit.last().action()).isEqualTo("reward.update");
    assertThat(audit.last().details()).containsKeys("title", "pointCost", "voucherValidDays");
  }

  @Test
  void aPartnerAdminDeactivatesItsRewardWithAReasonAndTheHistoryShowsIt() throws Exception {
    String coffee = create("Coffee");
    create("Tea");

    mvc.perform(get("/admin/my-store/rewards").with(partnerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(2)));
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewardStatus").value("deactivated"))
        .andExpect(jsonPath("$.assignmentStatus").value("removed"))
        .andExpect(jsonPath("$.removalReason").value("The machine is broken"));
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_DEACTIVATED"));
    mvc.perform(
            put("/admin/my-store/rewards/" + coffee)
                .with(partnerAdmin())
                .contentType(JSON)
                .content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_DEACTIVATED"));

    mvc.perform(get("/admin/reward-removals").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].rewardTitle").value("Coffee"))
        .andExpect(jsonPath("$.items[0].storeName").value("Cafe Mine"))
        .andExpect(jsonPath("$.items[0].reason").value("The machine is broken"))
        .andExpect(
            jsonPath("$.items[0].removedBy.id")
                .value(InMemoryStaffRepository.PARTNER_ADMIN.id().toString()))
        .andExpect(jsonPath("$.items[0].removedBy.role").value("partner_admin"));
    mvc.perform(get("/admin/rewards").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)));
    mvc.perform(get("/admin/rewards").param("includeDeactivated", "true").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(
            jsonPath("$.items[?(@.id == '" + coffee + "')].removalReason")
                .value(org.hamcrest.Matchers.contains("The machine is broken")));
    // Gone from the marketplace: no location, status deactivated.
    var changed = store.rewardRepository.findChangedSince(0);
    assertThat(changed.rewards().stream().filter(r -> r.reward().id().toString().equals(coffee)))
        .singleElement()
        .satisfies(r -> {
          assertThat(r.reward().active()).isFalse();
          assertThat(r.locations()).isEmpty();
        });
  }

  @Test
  void aPartnerAdminGets404ForARewardOfAnotherStoreAndNothingChanges() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards").with(partnerAdminB()).contentType(JSON).content(BODY))
        .andExpect(status().isCreated());
    String onlyOther = store.rewardRepository.findAll(true).get(0).reward().id().toString();
    audit.reset();

    mvc.perform(
            post("/admin/my-store/rewards/" + onlyOther + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());
    mvc.perform(
            put("/admin/my-store/rewards/" + onlyOther)
                .with(partnerAdmin())
                .contentType(JSON)
                .content(BODY))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/admin/my-store/rewards/" + UUID.randomUUID() + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());
    mvc.perform(get("/admin/my-store/rewards").with(partnerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(0)));

    assertThat(store.rewardRepository.findById(UUID.fromString(onlyOther)).orElseThrow().active())
        .isTrue();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aDeactivatedStoreCannotCreateEditOrDeactivate() throws Exception {
    String coffee = create("Coffee");
    store.partnerRepository.updateStatus(mine.id(), Partner.DEACTIVATED);

    mvc.perform(
            post("/admin/my-store/rewards").with(partnerAdmin()).contentType(JSON).content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_DEACTIVATED"));
    mvc.perform(
            put("/admin/my-store/rewards/" + coffee)
                .with(partnerAdmin())
                .contentType(JSON)
                .content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_DEACTIVATED"));
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_DEACTIVATED"));
  }

  @Test
  void theRemovalReasonIsRequiredAndAtLeastTenCharactersAfterTrimming() throws Exception {
    String coffee = create("Coffee");

    for (String body :
        List.of(
            "{}",
            "{\"reason\": null}",
            "{\"reason\": \"too short\"}",
            "{\"reason\": \"          \"}",
            "{\"reason\": \"   123456789   \"}")) {
      mvc.perform(
              post("/admin/my-store/rewards/" + coffee + "/removal")
                  .with(partnerAdmin())
                  .contentType(JSON)
                  .content(body))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content("{\"reason\": \"" + "x".repeat(1001) + "\"}"))
        .andExpect(status().isBadRequest());
    assertThat(store.rewardRepository.findById(UUID.fromString(coffee)).orElseThrow().active())
        .isTrue();

    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content("{\"reason\": \"  1234567890  \"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.removalReason").value("1234567890"));
  }
}
