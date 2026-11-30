package ro.upb.traveler.admin.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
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
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;

@WebMvcTest(
    controllers = PartnerController.class,
    properties = "traveler.security.issuer=" + InMemoryStaffRepository.ISSUER)
@Import({
  SecurityConfig.class,
  PartnerService.class,
  StaffAccountService.class,
  AdminTestBeans.class
})
class PartnerControllerTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String NEW_ACCOUNT =
      """
      {"storeName": "Cafe Central", "address": "Strada Republicii 1",
       "location": {"lat": 45.64, "lon": 25.59},
       "newAccount": {"email": "maria@example.ro", "name": "Maria Ionescu"}}
      """;

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryStaffAccountRepository accounts;
  @Autowired private FakeAuthentikClient authentik;
  @Autowired private InMemoryAuditLog audit;

  @BeforeEach
  void reset() {
    store.reset();
    accounts.reset();
    authentik.reset();
    audit.reset();
  }

  @Test
  void onlyTravelerAdministrationMayManagePartners() throws Exception {
    mvc.perform(get("/admin/partners")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), cityAdmin())) {
      mvc.perform(get("/admin/partners").with(who)).andExpect(status().isForbidden());
      mvc.perform(post("/admin/partners").with(who).contentType(JSON).content(NEW_ACCOUNT))
          .andExpect(status().isForbidden());
      mvc.perform(
              put("/admin/partners/" + UUID.randomUUID() + "/status")
                  .with(who)
                  .contentType(JSON)
                  .content("{\"status\": \"deactivated\"}"))
          .andExpect(status().isForbidden());
    }
    mvc.perform(get("/admin/partners").with(travelerAdmin())).andExpect(status().isOk());
    assertThat(store.partnerCount()).isZero();
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void onboardingAnswers201WithThePartnerTheSetupLinkAndALocation() throws Exception {
    mvc.perform(
            post("/admin/partners").with(travelerAdmin()).contentType(JSON).content(NEW_ACCOUNT))
        .andExpect(status().isCreated())
        .andExpect(
            header()
                .string(
                    "Location",
                    endsWith(
                        "/admin/partners/" + store.partnerRepository.findAll(true).get(0).id())))
        .andExpect(jsonPath("$.partner.storeName").value("Cafe Central"))
        .andExpect(jsonPath("$.partner.address").value("Strada Republicii 1"))
        .andExpect(jsonPath("$.partner.location.lat").value(45.64))
        .andExpect(jsonPath("$.partner.contactEmail").value("maria@example.ro"))
        .andExpect(jsonPath("$.partner.staffEmail").value("maria@example.ro"))
        .andExpect(jsonPath("$.partner.status").value("active"))
        .andExpect(
            jsonPath("$.setupLink").value("https://auth.test/if/flow/recovery/?flow_token=t100"));
    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .containsExactly("staff.create", "partner.create");
  }

  @Test
  void attachingToAnExistingAccountHasNoSetupLink() throws Exception {
    var user = authentik.seed("maria@example.ro", "Maria", "traveler-partners");
    var account =
        accounts.add(
            InMemoryStaffRepository.ISSUER, user.uuid(), "maria@example.ro", "partner", "active");

    mvc.perform(
            post("/admin/partners")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"storeName": "Cafe", "address": "Street 1", "location": {"lat": 45, "lon": 25},
                     "contactEmail": "store@example.ro", "staffUserId": "%s"}
                    """
                        .formatted(account.id())))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.partner.staffUserId").value(account.id().toString()))
        .andExpect(jsonPath("$.setupLink").value(nullValue()));
  }

  @Test
  void conflictsCarryTheirCode() throws Exception {
    mvc.perform(
            post("/admin/partners").with(travelerAdmin()).contentType(JSON).content(NEW_ACCOUNT))
        .andExpect(status().isCreated());
    mvc.perform(
            post("/admin/partners").with(travelerAdmin()).contentType(JSON).content(NEW_ACCOUNT))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
    UUID partnerAccount = store.partnerRepository.findAll(true).get(0).staffUserId();
    mvc.perform(
            post("/admin/partners")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"storeName": "Cafe", "address": "Street 1", "location": {"lat": 45, "lon": 25},
                     "staffUserId": "%s"}
                    """
                        .formatted(partnerAccount)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_EXISTS"));
  }

  @Test
  void invalidInputListsTheInvalidFields() throws Exception {
    mvc.perform(
            post("/admin/partners")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"storeName": " ", "address": "", "location": {"lat": 100, "lon": 25},
                     "contactEmail": "nope", "newAccount": {"email": "bad", "name": ""}}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(
            jsonPath("$.errors[*].field")
                .value(
                    containsInAnyOrder(
                        "storeName",
                        "address",
                        "location.lat",
                        "contactEmail",
                        "newAccount.email",
                        "newAccount.name")));
    mvc.perform(
            post("/admin/partners")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"storeName": "Cafe", "address": "Street 1", "location": {"lat": 45, "lon": 25}}
                    """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("newAccount"));
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void identityProviderDownAnswers502AndWritesNothing() throws Exception {
    authentik.setDown(true);

    mvc.perform(
            post("/admin/partners").with(travelerAdmin()).contentType(JSON).content(NEW_ACCOUNT))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.detail").value("The identity provider did not answer"));
    assertThat(store.partnerCount()).isZero();
    assertThat(accounts.size()).isZero();
  }

  @Test
  void listGetUpdateAndStatus() throws Exception {
    mvc.perform(
        post("/admin/partners").with(travelerAdmin()).contentType(JSON).content(NEW_ACCOUNT));
    String id = store.partnerRepository.findAll(true).get(0).id().toString();

    mvc.perform(get("/admin/partners").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].id").value(id));
    mvc.perform(get("/admin/partners/" + id).with(travelerAdmin()))
        .andExpect(jsonPath("$.storeName").value("Cafe Central"));
    mvc.perform(
            put("/admin/partners/" + id)
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"storeName": "Cafe Nou", "address": "Strada Noua 2",
                     "location": {"lat": 45.7, "lon": 25.6}, "contactEmail": "new@example.ro"}
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.storeName").value("Cafe Nou"))
        .andExpect(jsonPath("$.contactEmail").value("new@example.ro"));
    mvc.perform(
            put("/admin/partners/" + id + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"status\": \"deactivated\"}"))
        .andExpect(jsonPath("$.status").value("deactivated"));
    mvc.perform(get("/admin/partners").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(0)));
    mvc.perform(get("/admin/partners").param("includeDeactivated", "true").with(travelerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(1)));
    mvc.perform(
            put("/admin/partners/" + id + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"status\": \"gone\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/admin/partners/" + UUID.randomUUID()).with(travelerAdmin()))
        .andExpect(status().isNotFound());
  }
}
