package ro.upb.traveler.admin.staff;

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
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.time.Instant;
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
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;

@WebMvcTest(
    controllers = StaffController.class,
    properties = "traveler.security.issuer=" + InMemoryStaffRepository.ISSUER)
@Import({SecurityConfig.class, StaffAccountService.class, AdminTestBeans.class})
class StaffControllerTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryStaffAccountRepository accounts;
  @Autowired private FakeAuthentikClient authentik;
  @Autowired private InMemoryAuditLog audit;
  @Autowired private InMemoryRewardStore stores;

  @BeforeEach
  void reset() {
    stores.reset();
    stores.addPartner(STORE, "Cafe Central");
    accounts.reset();
    authentik.reset();
    audit.reset();
  }

  private StaffAccount shop() {
    AuthentikUser user = authentik.seed("shop@example.ro", "Shop Owner", "traveler-partners");
    return accounts.add(
        InMemoryStaffRepository.ISSUER, user.uuid(), "shop@example.ro", "partner", "active", STORE);
  }

  private static final UUID STORE = InMemoryStaffRepository.STORE_A;

  private static String roleBody(String role) {
    String store = StaffUser.isPartnerRole(role) ? ", \"partnerId\": \"" + STORE + "\"" : "";
    return "{\"role\": \"" + role + "\"" + store + "}";
  }

  private static String statusBody(String status) {
    return "{\"status\": \"" + status + "\"}";
  }

  @Test
  void onlyTravelerAdministrationMayUseTheStaffEndpoints() throws Exception {
    mvc.perform(get("/admin/staff")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), partnerAdmin(), cityAdmin())) {
      mvc.perform(get("/admin/staff").with(who)).andExpect(status().isForbidden());
      mvc.perform(post("/admin/staff").with(who).contentType(JSON).content("{}"))
          .andExpect(status().isForbidden());
    }
    mvc.perform(get("/admin/staff").with(travelerAdmin())).andExpect(status().isOk());
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void createAnswers201WithTheAccountTheSetupLinkAndALocation() throws Exception {
    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"ana@example.ro\", \"name\": \"Ana Popescu\", \"role\": \"city_admin\"}"))
        .andExpect(status().isCreated())
        .andExpect(
            header()
                .string("Location", endsWith("/admin/staff/" + accounts.findAll(true).get(0).id())))
        .andExpect(jsonPath("$.account.email").value("ana@example.ro"))
        .andExpect(jsonPath("$.account.name").value("Ana Popescu"))
        .andExpect(jsonPath("$.account.role").value("city_admin"))
        .andExpect(jsonPath("$.account.status").value("active"))
        .andExpect(jsonPath("$.account.twoFactorRequired").value(true))
        .andExpect(jsonPath("$.account.createdAt").exists())
        .andExpect(jsonPath("$.account.lastLoginAt").value(nullValue()))
        .andExpect(
            jsonPath("$.setupLink").value("https://auth.test/if/flow/recovery/?flow_token=t100"));
    assertThat(audit.last().action()).isEqualTo("staff.create");
  }

  @Test
  void invalidInputListsTheInvalidFields() throws Exception {
    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"email\": \"not-an-email\", \"name\": \" \", \"role\": \"boss\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(
            jsonPath("$.errors[*].field").value(containsInAnyOrder("email", "name", "role")));
    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"a@b.ro\", \"name\": \""
                        + "x".repeat(121)
                        + "\", \"role\": \"partner\", \"partnerId\": \""
                        + STORE
                        + "\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("name"));
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void aTakenEmailAnswers409WithItsCode() throws Exception {
    shop();

    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"shop@example.ro\", \"name\": \"Other\", \"role\": \"partner\", \"partnerId\": \""
                        + STORE
                        + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("EMAIL_TAKEN"))
        .andExpect(jsonPath("$.status").value(409));
  }

  @Test
  void whenAuthentikIsDownTheAnswerIs502AndNothingIsWritten() throws Exception {
    authentik.setDown(true);

    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"ana@example.ro\", \"name\": \"Ana\", \"role\": \"partner\", \"partnerId\": \""
                        + STORE
                        + "\"}"))
        .andExpect(status().isBadGateway())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("The identity provider did not answer"));
    assertThat(accounts.size()).isZero();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void theListSkipsDeactivatedAccountsUnlessAsked() throws Exception {
    shop();
    accounts.add(
        InMemoryStaffRepository.ISSUER, "gone", "off@example.ro", "partner", "deactivated");

    mvc.perform(get("/admin/staff").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].name").value("Shop Owner"));
    mvc.perform(get("/admin/staff?includeDeactivated=true").with(travelerAdmin()))
        .andExpect(
            jsonPath("$.items[*].email")
                .value(containsInAnyOrder("off@example.ro", "shop@example.ro")));
  }

  @Test
  void getAnswersTheAccountOr404() throws Exception {
    StaffAccount shop = shop();

    mvc.perform(get("/admin/staff/" + shop.id()).with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(shop.id().toString()))
        .andExpect(jsonPath("$.twoFactorRequired").value(false));
    mvc.perform(get("/admin/staff/" + UUID.randomUUID()).with(travelerAdmin()))
        .andExpect(status().isNotFound());
  }

  @Test
  void roleAndStatusChangesAnswerTheUpdatedAccount() throws Exception {
    StaffAccount shop = shop();
    String base = "/admin/staff/" + shop.id();

    mvc.perform(
            put(base + "/role")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(roleBody("city_admin")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("city_admin"))
        .andExpect(jsonPath("$.twoFactorRequired").value(true));
    mvc.perform(
            put(base + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(statusBody("deactivated")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"));
    mvc.perform(
            put(base + "/role")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(roleBody("partner")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"));
    mvc.perform(
            put(base + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(statusBody("gone")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void youCannotChangeYourOwnRoleOrDeactivateYourself() throws Exception {
    StaffAccount self =
        accounts.add(
            new StaffAccount(
                InMemoryStaffRepository.TRAVELER_ADMIN.id(),
                InMemoryStaffRepository.ISSUER,
                "x",
                "admin@example.ro",
                "traveler_admin",
                "active",
                null,
                Instant.now(),
                null));
    String base = "/admin/staff/" + self.id();

    mvc.perform(
            put(base + "/role")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(roleBody("partner")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SELF_CHANGE"));
    mvc.perform(
            put(base + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(statusBody("deactivated")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SELF_CHANGE"));
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aProtectedAuthentikAccountAnswers409WithItsCode() throws Exception {
    AuthentikUser root = authentik.seedProtected("akadmin@example.ro", true, "internal");
    authentik.seedProtected("bot@example.ro", false, "service_account");
    StaffAccount staff =
        accounts.add(
            InMemoryStaffRepository.ISSUER, root.uuid(), "akadmin@example.ro", "partner", "active");
    String base = "/admin/staff/" + staff.id();

    mvc.perform(
            put(base + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(statusBody("deactivated")))
        .andExpect(status().isConflict())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("PROTECTED_ACCOUNT"));
    mvc.perform(post(base + "/setup-link").with(travelerAdmin()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PROTECTED_ACCOUNT"));
    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"bot@example.ro\", \"name\": \"A\", \"role\": \"partner\", \"partnerId\": \""
                        + STORE
                        + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PROTECTED_ACCOUNT"));
    assertThat(authentik.changes()).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void anAuthentikUserOutsideTheStaffPathAnswers409WithItsCode() throws Exception {
    authentik.seedInPath("guest@example.ro", "users");
    AuthentikUser tourist = authentik.seedInPath("tourist@example.ro", "users");
    StaffAccount staff =
        accounts.add(
            InMemoryStaffRepository.ISSUER,
            tourist.uuid(),
            "tourist@example.ro",
            "partner",
            "active");
    String base = "/admin/staff/" + staff.id();

    mvc.perform(
            put(base + "/status")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(statusBody("deactivated")))
        .andExpect(status().isConflict())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("NOT_A_STAFF_ACCOUNT"));
    mvc.perform(
            put(base + "/role")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(roleBody("city_admin")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_A_STAFF_ACCOUNT"));
    mvc.perform(post(base + "/setup-link").with(travelerAdmin()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_A_STAFF_ACCOUNT"));
    mvc.perform(
            post("/admin/staff")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    "{\"email\": \"guest@example.ro\", \"name\": \"A\", \"role\": \"partner\", \"partnerId\": \""
                        + STORE
                        + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_A_STAFF_ACCOUNT"));
    assertThat(authentik.changes()).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aSetupLinkIsAnsweredOnce() throws Exception {
    StaffAccount shop = shop();

    mvc.perform(post("/admin/staff/" + shop.id() + "/setup-link").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.setupLink").value("https://auth.test/if/flow/recovery/?flow_token=t100"));
    assertThat(audit.last().action()).isEqualTo("staff.setup-link");
    assertThat(audit.last().details()).isEmpty();
  }
}
