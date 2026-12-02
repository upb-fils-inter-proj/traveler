package ro.upb.traveler.admin.features;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import ro.upb.traveler.admin.attraction.AttractionService;
import ro.upb.traveler.admin.attraction.DangerService;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.reward.RewardService;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.statistics.StatisticsService;
import ro.upb.traveler.admin.statistics.StoreStatisticsService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryFeatureFlags;
import ro.upb.traveler.admin.tourist.TouristService;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.voucher.VoucherRedemptionService;

/**
 * The guard of {@link RequiresFeature}: every endpoint of a feature answers 503 FEATURE_UNAVAILABLE
 * (problem+json, Retry-After) while the flag is off, without running the handler, works while it is
 * on, and the other features are not affected.
 */
@WebMvcTest
@Import({
  SecurityConfig.class,
  AttractionService.class,
  DangerService.class,
  StaffAccountService.class,
  PartnerService.class,
  RewardService.class,
  VoucherRedemptionService.class,
  StoreStatisticsService.class,
  InboxService.class,
  StatisticsService.class,
  TouristService.class,
  TouristIdentityService.class,
  FeatureAdminService.class,
  AdminTestBeans.class
})
class FeatureGuardTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String ID = UUID.randomUUID().toString();

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @Autowired private AppUsersApi appUsers;
  @Autowired private VouchersApi vouchers;
  @MockitoBean private AttractionsApi touristAttractions;

  /** One guarded endpoint: the feature, who calls it and the request. */
  private record Guarded(
      Feature feature, RequestPostProcessor who, MockHttpServletRequestBuilder request) {}

  private static java.util.List<Guarded> guarded() {
    return java.util.List.of(
        new Guarded(
            Feature.SCANNER,
            partner(),
            post("/admin/my-store/vouchers/redeem").contentType(JSON).content("{}")),
        new Guarded(
            Feature.DANGER,
            cityAdmin(),
            put("/admin/attractions/" + ID + "/danger").contentType(JSON).content("{}")),
        new Guarded(Feature.USERS, travelerAdmin(), get("/admin/tourists")),
        new Guarded(Feature.USERS, travelerAdmin(), post("/admin/tourists/" + ID + "/deactivate")),
        new Guarded(Feature.USERS, travelerAdmin(), post("/admin/tourists/" + ID + "/reactivate")),
        new Guarded(
            Feature.STAFF, travelerAdmin(), post("/admin/staff").contentType(JSON).content("{}")),
        new Guarded(
            Feature.STAFF,
            travelerAdmin(),
            put("/admin/staff/" + ID + "/role").contentType(JSON).content("{}")),
        new Guarded(
            Feature.STAFF,
            travelerAdmin(),
            put("/admin/staff/" + ID + "/status").contentType(JSON).content("{}")),
        new Guarded(Feature.STAFF, travelerAdmin(), post("/admin/staff/" + ID + "/setup-link")),
        new Guarded(
            Feature.PHOTOS,
            cityAdmin(),
            put("/admin/attractions/" + ID + "/photo").contentType("image/webp").content("x")),
        new Guarded(Feature.PHOTOS, cityAdmin(), get("/admin/attractions/" + ID + "/photo")));
  }

  @BeforeEach
  void reset() {
    table.clear();
    Mockito.reset(appUsers, vouchers, touristAttractions);
  }

  private int call(Guarded endpoint) throws Exception {
    return mvc.perform(endpoint.request().with(endpoint.who()))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  @Test
  void everyGuardedEndpointAnswers503WhileItsFeatureIsOff() throws Exception {
    for (Guarded endpoint : guarded()) {
      table.clear();
      table.with(endpoint.feature().key(), false, "unavailable: test");
      mvc.perform(endpoint.request().with(endpoint.who()))
          .andExpect(status().isServiceUnavailable())
          .andExpect(header().string("Retry-After", "10"))
          .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE))
          .andExpect(jsonPath("$.status").value(503))
          .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
          .andExpect(jsonPath("$.feature").value(endpoint.feature().key()));
    }
    verifyNoInteractions(appUsers, vouchers, touristAttractions);
  }

  @Test
  void everyGuardedEndpointRunsWhileItsFeatureIsOn() throws Exception {
    for (Guarded endpoint : guarded()) {
      assertThat(call(endpoint)).as(endpoint.request().toString()).isNotEqualTo(503);
    }
  }

  @Test
  void aManualSwitchOffGuardsTheSameWay() throws Exception {
    table.with("scanner", false, "manual: partner day");

    mvc.perform(
            post("/admin/my-store/vouchers/redeem").contentType(JSON).content("{}").with(partner()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"));
  }

  @Test
  void aFlagOnlyCutsItsOwnFeature() throws Exception {
    table.with("staff", false, "unavailable: authentik");
    table.with("scanner", false, "unavailable: tourist backend");

    // Reads that do not need authentik or the tourist backend keep working.
    mvc.perform(get("/admin/staff").with(travelerAdmin())).andExpect(status().isOk());
    mvc.perform(get("/admin/attractions").with(cityAdmin())).andExpect(status().isOk());
    assertThat(call(guardedFor(Feature.USERS))).isNotEqualTo(503);
    assertThat(call(guardedFor(Feature.DANGER))).isNotEqualTo(503);
    assertThat(call(guardedFor(Feature.PHOTOS))).isNotEqualTo(503);
  }

  @Test
  void theGuardDoesNotHideAuthenticationOrRoleErrors() throws Exception {
    table.with("users", false, "unavailable: tourist backend");

    mvc.perform(get("/admin/tourists")).andExpect(status().isUnauthorized());
    mvc.perform(get("/admin/tourists").with(partner())).andExpect(status().isForbidden());
  }

  @Test
  void everyFeatureGoesOffWhenTheDatabaseIsDown() throws Exception {
    table.breakDatabase(true);
    try {
      for (Guarded endpoint : guarded()) {
        assertThat(call(endpoint)).as(endpoint.request().toString()).isEqualTo(503);
      }
    } finally {
      table.breakDatabase(false);
    }
  }

  private static Guarded guardedFor(Feature feature) {
    return guarded().stream().filter(g -> g.feature() == feature).findFirst().orElseThrow();
  }
}
