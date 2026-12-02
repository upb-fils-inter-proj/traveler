package ro.upb.traveler.admin.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerAdminB;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerB;

import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import ro.upb.traveler.admin.attraction.AttractionService;
import ro.upb.traveler.admin.attraction.DangerService;
import ro.upb.traveler.admin.features.FeatureAdminService;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.reward.RewardService;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.statistics.StatisticsService;
import ro.upb.traveler.admin.statistics.StoreStatisticsService;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository;
import ro.upb.traveler.admin.tourist.TouristService;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;
import ro.upb.traveler.admin.voucher.VoucherRedemptionService;

/**
 * Data isolation by store (US-08.2, US-15): the accounts of store A (a partner and a partner admin)
 * cannot read or act on the data of store B, whatever the request says. The store always comes from
 * the signed-in account. Every partner endpoint is checked: the store, the rewards and their
 * creation, change and deactivation, the statistics and the voucher scan; and no partner endpoint
 * has an input that could name a store.
 */
@WebMvcTest
@Import({
  SecurityConfig.class,
  AttractionService.class,
  StaffAccountService.class,
  PartnerService.class,
  RewardService.class,
  VoucherRedemptionService.class,
  StoreStatisticsService.class,
  StatisticsService.class,
  InboxService.class,
  TouristIdentityService.class,
  DangerService.class,
  TouristService.class,
  FeatureAdminService.class,
  AdminTestBeans.class
})
class StoreIsolationTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String REASON = "{\"reason\": \"The machine is broken\"}";
  private static final String TOKEN_OF_B = "TRVV1.STORE-B.VOUCHER";
  private static final LocalDate DAY = LocalDate.parse("2026-12-10");

  /** The tourist backend client used by the danger flow. */
  @MockitoBean private AttractionsApi touristAttractions;

  @Autowired private MockMvc mvc;
  @Autowired private RequestMappingHandlerMapping handlerMapping;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryAuditLog audit;
  @Autowired private InMemoryStatisticsRepository stats;
  @Autowired private VouchersApi tourist;

  private Partner storeA;
  private Partner storeB;
  private UUID rewardOfA;
  private UUID secondOfA;
  private UUID rewardOfB;

  /** Both roles of every store: the vouchers and the statistics are for both. */
  private static final List<RequestPostProcessor> ACCOUNTS_OF_A =
      List.of(partner(), partnerAdmin());

  private static final List<RequestPostProcessor> ACCOUNTS_OF_B =
      List.of(partnerB(), partnerAdminB());

  @BeforeEach
  void setUp() throws Exception {
    store.reset();
    audit.reset();
    stats.reset();
    reset(tourist);
    storeA = store.addPartner(InMemoryStaffRepository.STORE_A, "Cafe A");
    storeB = store.addPartner(InMemoryStaffRepository.STORE_B, "Cafe B");
    rewardOfA = create("Of A", partnerAdmin());
    secondOfA = create("Second of A", partnerAdmin());
    rewardOfB = create("Of B", partnerAdminB());
    audit.reset();
    stats.add(rewardOfA, "Of A", storeA.id(), DAY, 3, 300);
    stats.add(secondOfA, "Second of A", storeA.id(), DAY, 2, 200);
    stats.add(rewardOfB, "Of B", storeB.id(), DAY, 40, 4000);
    // The tourist backend as it really answers: a voucher of store B is only valid at store B.
    doAnswer(
            call -> {
              RedeemRequest request = call.getArgument(0);
              if (!storeB.id().equals(request.getPartnerId())) {
                throw conflict("WRONG_STORE");
              }
              return new RedeemResult()
                  .voucherId(UUID.randomUUID())
                  .rewardId(rewardOfB)
                  .rewardTitle("Of B")
                  .pointsSpent(100)
                  .issuedAt(OffsetDateTime.parse("2026-12-01T09:30:00Z"))
                  .usedAt(OffsetDateTime.parse("2026-12-05T14:02:11Z"));
            })
        .when(tourist)
        .redeemVoucher(any(), anyString());
  }

  private UUID create(String title, RequestPostProcessor who) throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(who)
                .contentType(JSON)
                .content(
                    """
                    {"title": "%s", "description": "A reward", "pointCost": 100,
                     "voucherValidDays": 30}
                    """
                        .formatted(title)))
        .andExpect(status().isCreated());
    return store.rewardRepository.findAll(true).stream()
        .map(s -> s.reward())
        .filter(r -> r.title().equals(title))
        .findFirst()
        .orElseThrow()
        .id();
  }

  private static HttpClientErrorException conflict(String code) {
    return HttpClientErrorException.create(
        HttpStatus.CONFLICT,
        "Conflict",
        HttpHeaders.EMPTY,
        ("{\"code\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8),
        StandardCharsets.UTF_8);
  }

  private boolean active(UUID rewardId) {
    return store.rewardRepository.findById(rewardId).orElseThrow().active();
  }

  // ---- the store ----

  @Test
  void everyAccountSeesItsOwnStoreOnly() throws Exception {
    for (RequestPostProcessor who : ACCOUNTS_OF_A) {
      mvc.perform(get("/admin/my-store").with(who))
          .andExpect(jsonPath("$.id").value(storeA.id().toString()));
      // A store id in the request does not change which store is returned.
      mvc.perform(get("/admin/my-store").param("partnerId", storeB.id().toString()).with(who))
          .andExpect(jsonPath("$.id").value(storeA.id().toString()));
    }
    for (RequestPostProcessor who : ACCOUNTS_OF_B) {
      mvc.perform(get("/admin/my-store").with(who))
          .andExpect(jsonPath("$.id").value(storeB.id().toString()));
    }
  }

  // ---- rewards ----

  @Test
  void aPartnerAdminSeesTheRewardsOfItsOwnStoreOnly() throws Exception {
    mvc.perform(get("/admin/my-store/rewards").with(partnerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(
            jsonPath("$.items[*].rewardId")
                .value(containsInAnyOrder(rewardOfA.toString(), secondOfA.toString())));
    mvc.perform(get("/admin/my-store/rewards").with(partnerAdminB()))
        .andExpect(jsonPath("$.items", hasSize(1)))
        .andExpect(jsonPath("$.items[0].rewardId").value(rewardOfB.toString()));
    mvc.perform(
            get("/admin/my-store/rewards")
                .param("partnerId", storeB.id().toString())
                .param("storeId", storeB.id().toString())
                .with(partnerAdmin()))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(jsonPath("$.items[?(@.rewardId == '" + rewardOfB + "')]").isEmpty());
  }

  @Test
  void aPlainPartnerHasNoAccessToTheRewardEndpointsOfItsStore() throws Exception {
    mvc.perform(get("/admin/my-store/rewards").with(partner())).andExpect(status().isForbidden());
    mvc.perform(
            post("/admin/my-store/rewards")
                .with(partner())
                .contentType(JSON)
                .content(
                    "{\"title\": \"X\", \"description\": \"D\", \"pointCost\": 5,"
                        + " \"voucherValidDays\": 5}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/admin/my-store/rewards/" + rewardOfA + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isForbidden());

    assertThat(active(rewardOfA)).isTrue();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aNewRewardAlwaysBelongsToTheStoreOfTheSignedInAccount() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards")
                .param("partnerId", storeB.id().toString())
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    "{\"title\": \"Sneaky\", \"description\": \"D\", \"pointCost\": 5,"
                        + " \"voucherValidDays\": 5, \"partnerId\": \"%s\", \"storeId\": \"%s\"}"
                            .formatted(storeB.id(), storeB.id())))
        .andExpect(status().isCreated());

    UUID sneaky = create("Not a duplicate title", partnerAdminB());
    assertThat(store.rewardRepository.findById(sneaky).orElseThrow().partnerId())
        .isEqualTo(storeB.id());
    assertThat(
            store.rewardRepository.findAll(true).stream()
                .map(s -> s.reward())
                .filter(r -> r.title().equals("Sneaky"))
                .findFirst()
                .orElseThrow()
                .partnerId())
        .isEqualTo(storeA.id());
  }

  // ---- changes and removals ----

  @Test
  void aPartnerAdminCannotChangeOrDeactivateARewardOfAnotherStore() throws Exception {
    mvc.perform(
            put("/admin/my-store/rewards/" + rewardOfB)
                .with(partnerAdmin())
                .contentType(JSON)
                .content(
                    "{\"title\": \"Hacked\", \"description\": \"D\", \"pointCost\": 1,"
                        + " \"voucherValidDays\": 1}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/admin/my-store/rewards/" + rewardOfB + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());

    assertThat(active(rewardOfB)).isTrue();
    assertThat(store.rewardRepository.findById(rewardOfB).orElseThrow().title()).isEqualTo("Of B");
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void deactivatingTouchesTheOwnRewardEvenWhenTheRequestNamesAnotherStore() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards/" + rewardOfA + "/removal")
                .with(partnerAdmin())
                .param("partnerId", storeB.id().toString())
                .contentType(JSON)
                .content(
                    "{\"reason\": \"The machine is broken\", \"partnerId\": \"%s\", \"storeId\": \"%s\"}"
                        .formatted(storeB.id(), storeB.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignmentStatus").value("removed"));

    assertThat(active(rewardOfA)).isFalse();
    assertThat(active(rewardOfB)).isTrue();
    assertThat(audit.last().details()).containsEntry("partnerId", storeA.id().toString());
    // Store B still sees its reward as active.
    mvc.perform(get("/admin/my-store/rewards").with(partnerAdminB()))
        .andExpect(jsonPath("$.items[0].rewardStatus").value("active"));
  }

  @Test
  void theRemovalsOfOneStoreAreNotVisibleToTheOtherStoreOrToPartners() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards/" + rewardOfA + "/removal")
                .with(partnerAdmin())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isOk());

    mvc.perform(get("/admin/my-store/rewards").with(partnerAdminB()))
        .andExpect(jsonPath("$.items[*].removalReason").value(contains((String) null)));
    // Only Traveler Administration lists removals.
    for (RequestPostProcessor who :
        List.of(partner(), partnerAdmin(), partnerB(), partnerAdminB())) {
      mvc.perform(get("/admin/reward-removals").with(who)).andExpect(status().isForbidden());
    }
  }

  // ---- statistics ----

  @Test
  void bothRolesSeeTheStatisticsOfTheirOwnStoreOnly() throws Exception {
    for (RequestPostProcessor who : ACCOUNTS_OF_A) {
      mvc.perform(
              get("/admin/my-store/statistics")
                  .param("from", "2026-12-01")
                  .param("to", "2026-12-20")
                  .with(who))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.rewards", hasSize(2)))
          .andExpect(
              jsonPath("$.rewards[*].rewardId")
                  .value(containsInAnyOrder(rewardOfA.toString(), secondOfA.toString())));
    }
    for (RequestPostProcessor who : ACCOUNTS_OF_B) {
      mvc.perform(
              get("/admin/my-store/statistics")
                  .param("from", "2026-12-01")
                  .param("to", "2026-12-20")
                  .with(who))
          .andExpect(jsonPath("$.rewards", hasSize(1)))
          .andExpect(jsonPath("$.rewards[0].redemptions").value(40));
    }
  }

  @Test
  void aStoreIdInTheStatisticsRequestDoesNotShowAnotherStore() throws Exception {
    for (RequestPostProcessor who : ACCOUNTS_OF_A) {
      mvc.perform(
              get("/admin/my-store/statistics")
                  .param("from", "2026-12-10")
                  .param("to", "2026-12-10")
                  .param("partnerId", storeB.id().toString())
                  .param("storeId", storeB.id().toString())
                  .with(who))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.rewards[?(@.rewardId == '" + rewardOfB + "')]").isEmpty())
          .andExpect(jsonPath("$.days[0].redemptions").value(5));
    }
  }

  // ---- vouchers ----

  @Test
  void aVoucherOfAnotherStoreIsRefusedAsWrongStoreForBothRoles() throws Exception {
    for (RequestPostProcessor who : ACCOUNTS_OF_A) {
      mvc.perform(
              post("/admin/my-store/vouchers/redeem")
                  .with(who)
                  .contentType(JSON)
                  .content("{\"qrToken\": \"" + TOKEN_OF_B + "\"}"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("WRONG_STORE"));
    }
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void theScanAlwaysCarriesTheStoreOfTheSignedInAccountNotOneFromTheRequest() throws Exception {
    // A partner of A tries to pass itself off as store B: the body says B, the token is A's.
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(partner())
                .contentType(JSON)
                .content(
                    "{\"qrToken\": \"%s\", \"partnerId\": \"%s\"}"
                        .formatted(TOKEN_OF_B, storeB.id())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));

    // The partner of B scans the same voucher: it is B's store that is sent.
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(partnerB())
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN_OF_B + "\"}"))
        .andExpect(status().isOk());

    assertThat(audit.entries()).hasSize(1);
    assertThat(audit.last().actorStaffId()).isEqualTo(InMemoryStaffRepository.PARTNER_B.id());
    assertThat(audit.last().details()).containsEntry("partnerId", storeB.id().toString());
  }

  @Test
  void aPartnerAdminOfTheSameStoreScansToo() throws Exception {
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(partnerAdminB())
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN_OF_B + "\"}"))
        .andExpect(status().isOk());

    assertThat(audit.last().actorStaffId()).isEqualTo(InMemoryStaffRepository.PARTNER_ADMIN_B.id());
  }

  @Test
  void noPartnerRoleCanUseAnAdminEndpointToReachTheData() throws Exception {
    for (RequestPostProcessor who : List.of(partner(), partnerAdmin())) {
      for (String path :
          List.of(
              "/admin/partners/" + storeB.id(),
              "/admin/partners",
              "/admin/rewards/" + rewardOfB,
              "/admin/rewards",
              "/admin/reward-removals",
              "/admin/staff")) {
        mvc.perform(get(path).with(who)).andExpect(status().isForbidden());
      }
    }
  }

  // ---- no partner endpoint can name a store ----

  private static final Pattern STORE_NAME =
      Pattern.compile("(?i).*(partner|store|shop|merchant).*");

  @Test
  void noPartnerEndpointTakesAStoreFromTheRequest() {
    List<String> offenders = new ArrayList<>();
    int checked = 0;
    for (var entry : handlerMapping.getHandlerMethods().entrySet()) {
      RequestMappingInfo info = entry.getKey();
      if (info.getPathPatternsCondition() == null
          || info.getPathPatternsCondition().getPatternValues().stream()
              .noneMatch(p -> p.startsWith("/admin/my-store"))) {
        continue;
      }
      checked++;
      HandlerMethod handler = entry.getValue();
      String where = handler.getBeanType().getSimpleName() + "." + handler.getMethod().getName();
      info.getPathPatternsCondition()
          .getPatternValues()
          .forEach(p -> {
            java.util.regex.Matcher variables = Pattern.compile("\\{([^}]*)}").matcher(p);
            while (variables.find()) {
              if (STORE_NAME.matcher(variables.group(1)).matches()) {
                offenders.add(where + " path variable " + variables.group(1));
              }
            }
          });
      for (Parameter parameter : handler.getMethod().getParameters()) {
        String name = null;
        if (parameter.isAnnotationPresent(PathVariable.class)) {
          name = nameOf(parameter, parameter.getAnnotation(PathVariable.class).value());
        } else if (parameter.isAnnotationPresent(RequestParam.class)) {
          name = nameOf(parameter, parameter.getAnnotation(RequestParam.class).value());
        } else if (parameter.isAnnotationPresent(RequestHeader.class)) {
          name = nameOf(parameter, parameter.getAnnotation(RequestHeader.class).value());
        } else if (parameter.isAnnotationPresent(RequestPart.class)) {
          name = nameOf(parameter, parameter.getAnnotation(RequestPart.class).value());
        }
        if (name != null && STORE_NAME.matcher(name).matches()) {
          offenders.add(where + " parameter " + name);
        }
        if (parameter.isAnnotationPresent(RequestBody.class) && parameter.getType().isRecord()) {
          for (RecordComponent component : parameter.getType().getRecordComponents()) {
            if (STORE_NAME.matcher(component.getName()).matches()) {
              offenders.add(where + " body field " + component.getName());
            }
          }
        }
        if (!parameter.getType().getName().startsWith("java.")
            && !parameter.isAnnotationPresent(RequestBody.class)
            && parameter.getAnnotations().length == 0
            && !StaffAuthenticationHolder.isAuthentication(parameter.getType())) {
          // A model attribute binds query parameters by field name: it must not have a store field.
          for (java.lang.reflect.Field field : parameter.getType().getDeclaredFields()) {
            if (STORE_NAME.matcher(field.getName()).matches()) {
              offenders.add(where + " bound field " + field.getName());
            }
          }
        }
      }
    }

    assertThat(checked).as("the partner endpoints that were looked at").isGreaterThanOrEqualTo(7);
    assertThat(offenders).as("partner endpoints that take a store from the request").isEmpty();
  }

  private static String nameOf(Parameter parameter, String declared) {
    return declared.isEmpty() ? parameter.getName() : declared;
  }

  /** The signed-in staff member is the one parameter type that is not request data. */
  private static final class StaffAuthenticationHolder {
    static boolean isAuthentication(Class<?> type) {
      return StaffAuthentication.class.isAssignableFrom(type);
    }
  }
}
