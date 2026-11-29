package ro.upb.traveler.admin.reward;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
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
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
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

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryAuditLog audit;

  private Partner mine;
  private Partner other;

  @BeforeEach
  void reset() {
    store.reset();
    audit.reset();
    mine = store.addPartner(InMemoryStaffRepository.PARTNER.id(), "Cafe Mine");
    other = store.addPartner(UUID.randomUUID(), "Cafe Other");
  }

  private String create(String title, Partner... stores) throws Exception {
    String ids =
        String.join(",", java.util.Arrays.stream(stores).map(p -> "\"" + p.id() + "\"").toList());
    mvc.perform(
            post("/admin/rewards")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "%s", "description": "A reward", "pointCost": 150,
                     "voucherValidDays": 30, "partnerIds": [%s]}
                    """
                        .formatted(title, ids)))
        .andExpect(status().isCreated());
    return store.rewardRepository.findAll(true).stream()
        .filter(r -> r.title().equals(title))
        .findFirst()
        .orElseThrow()
        .id()
        .toString();
  }

  @Test
  void onlyTravelerAdministrationMayManageRewardsAndSeeRemovals() throws Exception {
    String id = create("Coffee", mine);
    mvc.perform(get("/admin/rewards")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), cityAdmin())) {
      mvc.perform(get("/admin/rewards").with(who)).andExpect(status().isForbidden());
      mvc.perform(get("/admin/rewards/" + id).with(who)).andExpect(status().isForbidden());
      mvc.perform(post("/admin/rewards").with(who).contentType(JSON).content("{}"))
          .andExpect(status().isForbidden());
      mvc.perform(put("/admin/rewards/" + id).with(who).contentType(JSON).content("{}"))
          .andExpect(status().isForbidden());
      mvc.perform(
              put("/admin/rewards/" + id + "/status")
                  .with(who)
                  .contentType(JSON)
                  .content("{\"status\": \"deactivated\"}"))
          .andExpect(status().isForbidden());
      mvc.perform(
              post("/admin/rewards/" + id + "/assignments")
                  .with(who)
                  .contentType(JSON)
                  .content("{\"partnerIds\": [\"" + other.id() + "\"]}"))
          .andExpect(status().isForbidden());
      mvc.perform(
              post("/admin/rewards/" + id + "/assignments/" + mine.id() + "/removal")
                  .with(who)
                  .contentType(JSON)
                  .content(REASON))
          .andExpect(status().isForbidden());
      mvc.perform(get("/admin/reward-removals").with(who)).andExpect(status().isForbidden());
    }
    mvc.perform(get("/admin/reward-removals").with(travelerAdmin())).andExpect(status().isOk());
    assertThat(store.rewardRepository.findAll(true)).hasSize(1);
    assertThat(store.rewardRepository.findById(UUID.fromString(id)).orElseThrow().active())
        .isTrue();
  }

  @Test
  void createAnswers201WithTheRewardItsAssignmentsAndALocation() throws Exception {
    mvc.perform(
            post("/admin/rewards")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "Free coffee", "description": "One coffee", "pointCost": 150,
                     "voucherValidDays": 30, "availableFrom": "2026-12-14T00:00:00Z",
                     "partnerIds": ["%s", "%s"]}
                    """
                        .formatted(mine.id(), other.id())))
        .andExpect(status().isCreated())
        .andExpect(
            header()
                .string(
                    "Location",
                    endsWith("/admin/rewards/" + store.rewardRepository.findAll(true).get(0).id())))
        .andExpect(jsonPath("$.title").value("Free coffee"))
        .andExpect(jsonPath("$.status").value("active"))
        .andExpect(jsonPath("$.pointCost").value(150))
        .andExpect(jsonPath("$.voucherValidDays").value(30))
        .andExpect(jsonPath("$.availableFrom").value("2026-12-14T00:00:00Z"))
        .andExpect(jsonPath("$.version").isNumber())
        .andExpect(jsonPath("$.assignments", hasSize(2)))
        .andExpect(jsonPath("$.assignments[0].storeName").value("Cafe Mine"))
        .andExpect(jsonPath("$.assignments[0].status").value("active"))
        .andExpect(jsonPath("$.assignments[0].partnerStatus").value("active"));
    assertThat(audit.last().action()).isEqualTo("reward.create");
  }

  @Test
  void invalidInputListsTheInvalidFields() throws Exception {
    mvc.perform(
            post("/admin/rewards")
                .with(travelerAdmin())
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
            post("/admin/rewards")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "X", "description": "D", "pointCost": 5, "voucherValidDays": 5,
                     "partnerIds": ["%s"]}
                    """
                        .formatted(UUID.randomUUID())))
        .andExpect(status().isNotFound());
    assertThat(store.rewardRepository.findAll(true)).isEmpty();
  }

  @Test
  void updateStatusAssignAndRemoveAsAdministrator() throws Exception {
    String id = create("Coffee", mine);

    mvc.perform(
            put("/admin/rewards/" + id)
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "Coffee", "description": "A reward", "pointCost": 200, "voucherValidDays": 30}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pointCost").value(200));
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"partnerIds\": [\"" + other.id() + "\"]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignments", hasSize(2)));
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"partnerIds\": []}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments/" + other.id() + "/removal")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"reason\": \"short\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("reason"))
        .andExpect(jsonPath("$.errors[0].message").value("must have at least 10 characters"));
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments/" + other.id() + "/removal")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignments[1].status").value("removed"))
        .andExpect(jsonPath("$.assignments[1].removalReason").value("The machine is broken"));
    mvc.perform(
            post("/admin/rewards/" + id + "/assignments/" + other.id() + "/removal")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_REMOVED"));
    mvc.perform(
            put("/admin/rewards/" + id + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(jsonPath("$.status").value("deactivated"));
    mvc.perform(get("/admin/rewards").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(0)));
    mvc.perform(get("/admin/rewards").param("includeDeactivated", "true").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)));
    mvc.perform(get("/admin/rewards/" + UUID.randomUUID()).with(travelerAdmin()))
        .andExpect(status().isNotFound());
  }

  @Test
  void aDeactivatedStoreCannotBeAssignedAndTheAnswerHasItsCode() throws Exception {
    String id = create("Coffee");
    store.partnerRepository.updateStatus(other.id(), Partner.DEACTIVATED);

    mvc.perform(
            post("/admin/rewards/" + id + "/assignments")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"partnerIds\": [\"" + other.id() + "\"]}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PARTNER_DEACTIVATED"));
  }

  @Test
  void onlyPartnersUseMyStore() throws Exception {
    String id = create("Coffee", mine);
    mvc.perform(get("/admin/my-store")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(cityAdmin(), travelerAdmin())) {
      mvc.perform(get("/admin/my-store").with(who)).andExpect(status().isForbidden());
      mvc.perform(get("/admin/my-store/rewards").with(who)).andExpect(status().isForbidden());
      mvc.perform(
              post("/admin/my-store/rewards/" + id + "/removal")
                  .with(who)
                  .contentType(JSON)
                  .content(REASON))
          .andExpect(status().isForbidden());
    }
    assertThat(
            store
                .rewardRepository
                .findAssignment(UUID.fromString(id), mine.id())
                .orElseThrow()
                .active())
        .isTrue();
  }

  @Test
  void aPartnerSeesAndRemovesRewardsOfItsOwnStore() throws Exception {
    String coffee = create("Coffee", mine, other);
    create("Only other", other);

    mvc.perform(get("/admin/my-store").with(partner()))
        .andExpect(jsonPath("$.id").value(mine.id().toString()))
        .andExpect(jsonPath("$.storeName").value("Cafe Mine"));
    mvc.perform(get("/admin/my-store/rewards").with(partner()))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].rewardId").value(coffee))
        .andExpect(jsonPath("$.items[0].assignmentStatus").value("active"))
        .andExpect(jsonPath("$.items[0].rewardStatus").value("active"));
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignmentStatus").value("removed"))
        .andExpect(jsonPath("$.removalReason").value("The machine is broken"));
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_REMOVED"));

    mvc.perform(get("/admin/reward-removals").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].rewardTitle").value("Coffee"))
        .andExpect(jsonPath("$.items[0].storeName").value("Cafe Mine"))
        .andExpect(jsonPath("$.items[0].reason").value("The machine is broken"))
        .andExpect(
            jsonPath("$.items[0].removedBy.id")
                .value(InMemoryStaffRepository.PARTNER.id().toString()));
    mvc.perform(
            get("/admin/reward-removals")
                .param("partnerId", other.id().toString())
                .with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(0)));
    // The other store still offers it.
    assertThat(
            store
                .rewardRepository
                .findAssignment(UUID.fromString(coffee), other.id())
                .orElseThrow()
                .active())
        .isTrue();
  }

  @Test
  void aPartnerGets404ForARewardOfAnotherStoreAndNothingChanges() throws Exception {
    String onlyOther = create("Only other", other);

    mvc.perform(
            post("/admin/my-store/rewards/" + onlyOther + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/admin/my-store/rewards/" + UUID.randomUUID() + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());
    assertThat(
            store
                .rewardRepository
                .findAssignment(UUID.fromString(onlyOther), other.id())
                .orElseThrow()
                .active())
        .isTrue();
    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .containsExactly("reward.create");
  }

  @Test
  void theRemovalReasonIsRequiredAndAtLeastTenCharacters() throws Exception {
    String coffee = create("Coffee", mine);

    for (String body :
        List.of(
            "{}",
            "{\"reason\": null}",
            "{\"reason\": \"too short\"}",
            "{\"reason\": \"          \"}")) {
      mvc.perform(
              post("/admin/my-store/rewards/" + coffee + "/removal")
                  .with(partner())
                  .contentType(JSON)
                  .content(body))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            post("/admin/my-store/rewards/" + coffee + "/removal")
                .with(partner())
                .contentType(JSON)
                .content("{\"reason\": \"" + "x".repeat(1001) + "\"}"))
        .andExpect(status().isBadRequest());
    assertThat(
            store
                .rewardRepository
                .findAssignment(UUID.fromString(coffee), mine.id())
                .orElseThrow()
                .active())
        .isTrue();
  }
}
