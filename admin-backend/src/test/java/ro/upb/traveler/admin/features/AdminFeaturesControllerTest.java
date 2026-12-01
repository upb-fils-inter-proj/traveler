package ro.upb.traveler.admin.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryFeatureFlags;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;

@WebMvcTest(
    controllers = AdminFeaturesController.class,
    properties = "traveler.security.issuer=" + InMemoryStaffRepository.ISSUER)
@Import({SecurityConfig.class, FeatureAdminService.class, AdminTestBeans.class})
class AdminFeaturesControllerTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @Autowired private InMemoryAuditLog audit;

  @BeforeEach
  void reset() {
    table.clear();
    audit.reset();
  }

  @Test
  void theListHasEveryKeyOn() throws Exception {
    mvc.perform(get("/admin/features/details").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.flags.length()").value(5))
        .andExpect(jsonPath("$.flags[0].key").value("scanner"))
        .andExpect(jsonPath("$.flags[0].enabled").value(true))
        .andExpect(jsonPath("$.flags[?(@.enabled == false)]").isEmpty())
        .andExpect(jsonPath("$.updatedAt").isString());
  }

  @Test
  void theDetailsShowWhyAFeatureIsOff() throws Exception {
    table.with("staff", false, "unavailable: authentik");
    table.with("photos", false, "manual: bucket migration");

    mvc.perform(get("/admin/features/details").with(travelerAdmin()))
        .andExpect(jsonPath("$.flags[?(@.key == 'staff')].reason").value("unavailable: authentik"))
        .andExpect(jsonPath("$.flags[?(@.key == 'staff')].manual").value(false))
        .andExpect(jsonPath("$.flags[?(@.key == 'photos')].manual").value(true));
  }

  @Test
  void everyRoleReadsTheFlagsAndTheyHaveEveryKey() throws Exception {
    for (var who : List.of(partner(), cityAdmin(), travelerAdmin())) {
      mvc.perform(get("/admin/features").with(who))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.flags.length()").value(5))
          .andExpect(jsonPath("$.flags[0].key").value("scanner"))
          .andExpect(jsonPath("$.flags[0].enabled").value(true))
          .andExpect(jsonPath("$.flags[0].reason").doesNotExist())
          .andExpect(jsonPath("$.updatedAt").isString());
    }
  }

  @Test
  void theFlagsShowOnlyACoarseReasonAndNothingSensitive() throws Exception {
    table.with("staff", false, "unavailable: authentik");
    table.with("photos", false, "manual: bucket migration for ops@example.org");

    String body =
        mvc.perform(get("/admin/features").with(partner()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.flags[?(@.key == 'staff')].enabled").value(false))
            .andExpect(jsonPath("$.flags[?(@.key == 'staff')].reason").value("unavailable"))
            .andExpect(jsonPath("$.flags[?(@.key == 'photos')].reason").value("maintenance"))
            .andExpect(jsonPath("$.flags[0].manual").doesNotExist())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(body).doesNotContain("authentik").doesNotContain("bucket").doesNotContain("ops@");
  }

  @Test
  void theFlagsNeedASignedInStaffAccount() throws Exception {
    mvc.perform(get("/admin/features")).andExpect(status().isUnauthorized());
  }

  @Test
  void onlyTravelerAdministrationMayUseTheDetailsAndSwitchFlags() throws Exception {
    mvc.perform(get("/admin/features/details").with(cityAdmin())).andExpect(status().isForbidden());
    mvc.perform(get("/admin/features/details").with(partner())).andExpect(status().isForbidden());
    mvc.perform(
            put("/admin/features/scanner")
                .with(partner())
                .contentType(JSON)
                .content("{\"enabled\":false}"))
        .andExpect(status().isForbidden());
    mvc.perform(delete("/admin/features/scanner").with(cityAdmin()))
        .andExpect(status().isForbidden());
    mvc.perform(
            put("/admin/features/scanner")
                .with(cityAdmin())
                .contentType(JSON)
                .content("{\"enabled\":false}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/admin/features/details")).andExpect(status().isUnauthorized());
    assertThat(table.findAll()).isEmpty();
  }

  @Test
  void aFlagIsSwitchedOffByHandWithAManualReasonAndAnAuditRow() throws Exception {
    mvc.perform(
            put("/admin/features/scanner")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"enabled\":false,\"reason\":\"partner day\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.key").value("scanner"))
        .andExpect(jsonPath("$.enabled").value(false))
        .andExpect(jsonPath("$.reason").value("manual: partner day"))
        .andExpect(jsonPath("$.manual").value(true));

    assertThat(table.row("scanner").isManual()).isTrue();
    assertThat(audit.entries()).hasSize(1);
    assertThat(audit.last().action()).isEqualTo("feature.set");
    assertThat(audit.last().entityType()).isEqualTo("feature_flag");
    assertThat(audit.last().entityId()).isEqualTo("scanner");
    assertThat(audit.last().details())
        .containsEntry("enabled", false)
        .containsEntry("reason", "manual: partner day");
  }

  @Test
  void aReleasedFlagIsOnAgainAndLeftToTheMonitor() throws Exception {
    table.with("scanner", false, "manual: partner day");

    mvc.perform(delete("/admin/features/scanner").with(travelerAdmin()))
        .andExpect(status().isNoContent());

    assertThat(table.row("scanner")).isNull();
    assertThat(audit.last().action()).isEqualTo("feature.release");
  }

  @Test
  void anUnknownKeyIs404() throws Exception {
    mvc.perform(
            put("/admin/features/nothing")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"enabled\":false}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("FEATURE_NOT_FOUND"));
    mvc.perform(delete("/admin/features/nothing").with(travelerAdmin()))
        .andExpect(status().isNotFound());
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aBodyWithoutEnabledIsInvalid() throws Exception {
    mvc.perform(
            put("/admin/features/scanner")
                .with(travelerAdmin())
                .contentType(JSON)
                .content("{\"reason\":\"x\"}"))
        .andExpect(status().isBadRequest());
    assertThat(table.findAll()).isEmpty();
  }
}
