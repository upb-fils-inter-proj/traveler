package ro.upb.traveler.admin.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.token;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import ro.upb.traveler.admin.attraction.AttractionService;
import ro.upb.traveler.admin.attraction.DangerService;
import ro.upb.traveler.admin.features.FeatureAdminService;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.reward.RewardService;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.statistics.StatisticsService;
import ro.upb.traveler.admin.statistics.StoreStatisticsService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.tourist.TouristService;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.voucher.VoucherRedemptionService;

/**
 * Walks every mapped /admin endpoint and checks who may call it. The table below is the decision: a
 * new controller under /admin fails this test until it is added here and to the access rules in
 * {@link SecurityConfig}. Only the role check is asserted, not what the endpoint then answers.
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
  TouristIdentityService.class,
  StatisticsService.class,
  TouristService.class,
  FeatureAdminService.class,
  AdminTestBeans.class
})
class AdminAccessMatrixTest {

  /** The tourist backend client used by the danger flow. */
  @MockitoBean private AttractionsApi touristAttractions;

  private static final String PARTNER = "partner";
  private static final String PARTNER_ADMIN = "partner_admin";
  private static final String CITY_ADMIN = "city_admin";
  private static final String TRAVELER_ADMIN = "traveler_admin";

  /**
   * Path prefix to the roles that may call everything below it; the longest matching prefix
   * decides.
   */
  private static final Map<String, Set<String>> ALLOWED =
      Map.ofEntries(
          Map.entry("/admin/me", Set.of(PARTNER, PARTNER_ADMIN, CITY_ADMIN, TRAVELER_ADMIN)),
          Map.entry("/admin/attractions", Set.of(CITY_ADMIN, TRAVELER_ADMIN)),
          Map.entry("/admin/staff", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/partners", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/rewards", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/reward-removals", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/features", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/my-store", Set.of(PARTNER, PARTNER_ADMIN)),
          Map.entry("/admin/my-store/rewards", Set.of(PARTNER_ADMIN)),
          Map.entry("/admin/statistics", Set.of(CITY_ADMIN, TRAVELER_ADMIN)),
          Map.entry("/admin/statistics/rewards", Set.of(TRAVELER_ADMIN)),
          Map.entry("/admin/tourists", Set.of(TRAVELER_ADMIN)));

  private static final Map<String, RequestPostProcessor> TOKENS =
      Map.of(
          PARTNER, partner(),
          PARTNER_ADMIN, partnerAdmin(),
          CITY_ADMIN, cityAdmin(),
          TRAVELER_ADMIN, travelerAdmin());

  @Autowired private MockMvc mvc;
  @Autowired private RequestMappingHandlerMapping handlerMapping;

  private record Endpoint(HttpMethod method, String pattern) {
    String path() {
      return pattern.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    }

    @Override
    public String toString() {
      return method + " " + pattern;
    }
  }

  private List<Endpoint> adminEndpoints() {
    List<Endpoint> endpoints = new ArrayList<>();
    for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
      Set<String> patterns =
          info.getPathPatternsCondition() == null
              ? Set.of()
              : info.getPathPatternsCondition().getPatternValues();
      Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
      for (String pattern : patterns) {
        if (!pattern.startsWith("/admin")) {
          continue;
        }
        if (methods.isEmpty()) {
          endpoints.add(new Endpoint(HttpMethod.GET, pattern));
        }
        methods.forEach(m -> endpoints.add(new Endpoint(HttpMethod.valueOf(m.name()), pattern)));
      }
    }
    return endpoints;
  }

  /** Rules for one method of a path, where the other methods follow the prefix table. */
  private static final Map<String, Set<String>> ALLOWED_BY_METHOD =
      Map.of("GET /admin/features", Set.of(PARTNER, PARTNER_ADMIN, CITY_ADMIN, TRAVELER_ADMIN));

  private static Set<String> allowedRoles(Endpoint endpoint) {
    if (ALLOWED_BY_METHOD.containsKey(endpoint.toString())) {
      return ALLOWED_BY_METHOD.get(endpoint.toString());
    }
    return ALLOWED.entrySet().stream()
        .filter(rule ->
            endpoint.pattern().equals(rule.getKey())
                || endpoint.pattern().startsWith(rule.getKey() + "/"))
        .max(java.util.Comparator.comparingInt(rule -> rule.getKey().length()))
        .map(Map.Entry::getValue)
        .orElse(null);
  }

  private int status(Endpoint endpoint, RequestPostProcessor who) throws Exception {
    var request =
        request(endpoint.method(), endpoint.path())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}");
    if (who != null) {
      request.with(who);
    }
    return mvc.perform(request).andReturn().getResponse().getStatus();
  }

  @Test
  void everyAdminEndpointHasAnAccessDecision() {
    List<Endpoint> undecided =
        adminEndpoints().stream().filter(e -> allowedRoles(e) == null).toList();

    assertThat(undecided)
        .as("Add these endpoints to ALLOWED here and to the access rules of SecurityConfig")
        .isEmpty();
  }

  @Test
  void theWalkFindsTheEndpointsOfEveryController() {
    Set<String> found = new TreeSet<>();
    adminEndpoints().forEach(e -> found.add(e.toString()));

    assertThat(found)
        .contains(
            "GET /admin/me",
            "GET /admin/attractions",
            "POST /admin/attractions",
            "PUT /admin/attractions/{id}/photo",
            "PUT /admin/attractions/{id}/danger",
            "GET /admin/staff",
            "POST /admin/staff",
            "PUT /admin/staff/{id}/role",
            "PUT /admin/staff/{id}/status",
            "POST /admin/staff/{id}/setup-link",
            "GET /admin/partners",
            "POST /admin/partners",
            "GET /admin/partners/{id}",
            "PUT /admin/partners/{id}",
            "PUT /admin/partners/{id}/status",
            "GET /admin/rewards",
            "GET /admin/rewards/{id}",
            "GET /admin/reward-removals",
            "GET /admin/my-store",
            "GET /admin/my-store/rewards",
            "POST /admin/my-store/rewards",
            "PUT /admin/my-store/rewards/{rewardId}",
            "POST /admin/my-store/rewards/{rewardId}/removal",
            "POST /admin/my-store/vouchers/redeem",
            "GET /admin/my-store/statistics",
            "GET /admin/statistics",
            "GET /admin/statistics/rewards",
            "GET /admin/tourists",
            "POST /admin/tourists/{id}/deactivate",
            "POST /admin/tourists/{id}/reactivate");
  }

  @Test
  void travelerAdministrationHasNoWriteEndpointForRewards() {
    Set<String> found = new TreeSet<>();
    adminEndpoints().forEach(e -> found.add(e.toString()));

    assertThat(found)
        .filteredOn(e -> e.contains(" /admin/rewards"))
        .as("only reads: every reward is written through /admin/my-store/rewards")
        .allMatch(e -> e.startsWith("GET "));
  }

  @Test
  void eachRoleIsAllowedOrDeniedExactlyAsDecided() throws Exception {
    List<String> wrong = new ArrayList<>();
    for (Endpoint endpoint : adminEndpoints()) {
      Set<String> allowed = allowedRoles(endpoint);
      for (var token : TOKENS.entrySet()) {
        int status = status(endpoint, token.getValue());
        boolean passed = status != 401 && status != 403;
        boolean expected = allowed != null && allowed.contains(token.getKey());
        if (passed != expected) {
          wrong.add(token.getKey() + " on " + endpoint + " answered " + status);
        } else if (!expected && status != 403) {
          wrong.add(token.getKey() + " on " + endpoint + " should be 403 but was " + status);
        }
      }
    }
    assertThat(wrong).isEmpty();
  }

  @Test
  void aTokenWithoutAnActiveStaffRowAndNoTokenAreRefusedEverywhere() throws Exception {
    for (Endpoint endpoint : adminEndpoints()) {
      assertThat(status(endpoint, token("unknown-subject")))
          .as("unknown staff on %s", endpoint)
          .isEqualTo(403);
      assertThat(status(endpoint, null)).as("no token on %s", endpoint).isEqualTo(401);
    }
  }

  @Test
  void aWriteOnAdminRewardsIsDeniedToEveryRoleEvenTravelerAdministration() throws Exception {
    for (var token : TOKENS.entrySet()) {
      for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)) {
        for (String path :
            List.of(
                "/admin/rewards",
                "/admin/rewards/" + UUID.randomUUID(),
                "/admin/rewards/" + UUID.randomUUID() + "/status",
                "/admin/rewards/" + UUID.randomUUID() + "/assignments")) {
          int status =
              mvc.perform(
                      request(method, path)
                          .with(token.getValue())
                          .contentType(MediaType.APPLICATION_JSON)
                          .content("{}"))
                  .andReturn()
                  .getResponse()
                  .getStatus();
          assertThat(status).as("%s %s %s", token.getKey(), method, path).isEqualTo(403);
        }
      }
    }
  }

  @Test
  void aPathNoRuleNamesIsDeniedToEveryRole() throws Exception {
    for (var token : TOKENS.entrySet()) {
      for (String path :
          List.of(
              "/admin/rewards-extra",
              "/admin/partner",
              "/admin/staff-extra",
              "/admin/me/other",
              "/admin")) {
        int status =
            mvc.perform(request(HttpMethod.GET, path).with(token.getValue()))
                .andReturn()
                .getResponse()
                .getStatus();
        assertThat(status).as("%s on %s", token.getKey(), path).isEqualTo(403);
      }
    }
  }
}
