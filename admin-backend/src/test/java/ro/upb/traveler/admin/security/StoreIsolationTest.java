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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partnerB;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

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
 * Data isolation by store (US-08.2): partner A cannot read or act on the data of partner B's store,
 * whatever the request says. The store always comes from the signed-in account. Every partner
 * endpoint is checked: the store, the rewards and their removal, the statistics and the voucher
 * scan; and no partner endpoint has an input that could name a store.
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
  private UUID onlyAtA;
  private UUID onlyAtB;
  private UUID atBoth;

  @BeforeEach
  void setUp() throws Exception {
    store.reset();
    audit.reset();
    stats.reset();
    reset(tourist);
    storeA = store.addPartner(InMemoryStaffRepository.PARTNER.id(), "Cafe A");
    storeB = store.addPartner(InMemoryStaffRepository.PARTNER_B.id(), "Cafe B");
    onlyAtA = create("Only at A", storeA);
    onlyAtB = create("Only at B", storeB);
    atBoth = create("At both", storeA, storeB);
    audit.reset();
    stats.add(onlyAtA, "Only at A", storeA.id(), DAY, 3, 300);
    stats.add(atBoth, "At both", storeA.id(), DAY, 2, 200);
    stats.add(onlyAtB, "Only at B", storeB.id(), DAY, 40, 4000);
    stats.add(atBoth, "At both", storeB.id(), DAY, 50, 5000);
    // The tourist backend as it really answers: a voucher of store B is only valid at store B.
    doAnswer(
            call -> {
              RedeemRequest request = call.getArgument(0);
              if (!storeB.id().equals(request.getPartnerId())) {
                throw conflict("WRONG_STORE");
              }
              return new RedeemResult()
                  .voucherId(UUID.randomUUID())
                  .rewardId(onlyAtB)
                  .rewardTitle("Only at B")
                  .pointsSpent(100)
                  .issuedAt(OffsetDateTime.parse("2026-12-01T09:30:00Z"))
                  .usedAt(OffsetDateTime.parse("2026-12-05T14:02:11Z"));
            })
        .when(tourist)
        .redeemVoucher(any(), anyString());
  }

  private UUID create(String title, Partner... stores) throws Exception {
    String ids =
        String.join(",", java.util.Arrays.stream(stores).map(p -> "\"" + p.id() + "\"").toList());
    mvc.perform(
            post("/admin/rewards")
                .with(travelerAdmin())
                .contentType(JSON)
                .content(
                    """
                    {"title": "%s", "description": "A reward", "pointCost": 100,
                     "voucherValidDays": 30, "partnerIds": [%s]}
                    """
                        .formatted(title, ids)))
        .andExpect(status().isCreated());
    return store.rewardRepository.findAll(true).stream()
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

  private boolean active(UUID rewardId, Partner partner) {
    return store.rewardRepository.findAssignment(rewardId, partner.id()).orElseThrow().active();
  }

  // ---- the store ----

  @Test
  void eachPartnerSeesItsOwnStoreOnly() throws Exception {
    mvc.perform(get("/admin/my-store").with(partner()))
        .andExpect(jsonPath("$.id").value(storeA.id().toString()));
    mvc.perform(get("/admin/my-store").with(partnerB()))
        .andExpect(jsonPath("$.id").value(storeB.id().toString()));
    // A store id in the request does not change which store is returned.
    mvc.perform(get("/admin/my-store").param("partnerId", storeB.id().toString()).with(partner()))
        .andExpect(jsonPath("$.id").value(storeA.id().toString()));
  }

  // ---- rewards ----

  @Test
  void aPartnerSeesTheRewardsOfItsOwnStoreOnly() throws Exception {
    mvc.perform(get("/admin/my-store/rewards").with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(
            jsonPath("$.items[*].rewardId")
                .value(containsInAnyOrder(onlyAtA.toString(), atBoth.toString())));
    mvc.perform(get("/admin/my-store/rewards").with(partnerB()))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(
            jsonPath("$.items[*].rewardId")
                .value(containsInAnyOrder(onlyAtB.toString(), atBoth.toString())));
    mvc.perform(
            get("/admin/my-store/rewards")
                .param("partnerId", storeB.id().toString())
                .param("storeId", storeB.id().toString())
                .with(partner()))
        .andExpect(jsonPath("$.items", hasSize(2)))
        .andExpect(jsonPath("$.items[?(@.rewardId == '" + onlyAtB + "')]").isEmpty());
  }

  // ---- removals ----

  @Test
  void aPartnerCannotRemoveARewardThatOnlyAnotherStoreOffers() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards/" + onlyAtB + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isNotFound());

    assertThat(active(onlyAtB, storeB)).isTrue();
    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .doesNotContain("reward.assignment-removed");
  }

  @Test
  void removingASharedRewardOnlyTouchesTheOwnStoreEvenWhenTheRequestNamesAnotherStore()
      throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards/" + atBoth + "/removal")
                .with(partner())
                .param("partnerId", storeB.id().toString())
                .contentType(JSON)
                .content(
                    "{\"reason\": \"The machine is broken\", \"partnerId\": \"%s\", \"storeId\": \"%s\"}"
                        .formatted(storeB.id(), storeB.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.assignmentStatus").value("removed"));

    assertThat(active(atBoth, storeA)).isFalse();
    assertThat(active(atBoth, storeB)).isTrue();
    assertThat(audit.last().details()).containsEntry("partnerId", storeA.id().toString());
    // Store B still sees it as active, and B's removal list is empty.
    mvc.perform(get("/admin/my-store/rewards").with(partnerB()))
        .andExpect(
            jsonPath("$.items[?(@.rewardId == '" + atBoth + "')].assignmentStatus")
                .value(contains("active")));
  }

  @Test
  void theRemovalsOfOnePartnerAreNotVisibleToTheOtherPartner() throws Exception {
    mvc.perform(
            post("/admin/my-store/rewards/" + atBoth + "/removal")
                .with(partner())
                .contentType(JSON)
                .content(REASON))
        .andExpect(status().isOk());

    mvc.perform(get("/admin/my-store/rewards").with(partnerB()))
        .andExpect(
            jsonPath("$.items[*].removalReason").value(contains((String) null, (String) null)));
    // Only Traveler Administration lists removals.
    mvc.perform(get("/admin/reward-removals").with(partnerB())).andExpect(status().isForbidden());
    mvc.perform(get("/admin/reward-removals").with(partner())).andExpect(status().isForbidden());
  }

  // ---- statistics ----

  @Test
  void aPartnerSeesTheStatisticsOfItsOwnStoreOnly() throws Exception {
    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-01")
                .param("to", "2026-12-20")
                .with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards", hasSize(2)))
        .andExpect(
            jsonPath("$.rewards[*].rewardId")
                .value(containsInAnyOrder(onlyAtA.toString(), atBoth.toString())))
        .andExpect(
            jsonPath("$.rewards[?(@.rewardId == '" + atBoth + "')].redemptions")
                .value(contains(2)));
    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-01")
                .param("to", "2026-12-20")
                .with(partnerB()))
        .andExpect(
            jsonPath("$.rewards[?(@.rewardId == '" + atBoth + "')].redemptions")
                .value(contains(50)))
        .andExpect(jsonPath("$.rewards[?(@.rewardId == '" + onlyAtA + "')]").isEmpty());
  }

  @Test
  void aStoreIdInTheStatisticsRequestDoesNotShowAnotherStore() throws Exception {
    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-10")
                .param("to", "2026-12-10")
                .param("partnerId", storeB.id().toString())
                .param("storeId", storeB.id().toString())
                .with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards[?(@.rewardId == '" + onlyAtB + "')]").isEmpty())
        .andExpect(jsonPath("$.days[0].redemptions").value(5));
  }

  // ---- vouchers ----

  @Test
  void aVoucherOfAnotherStoreIsRefusedAsWrongStore() throws Exception {
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(partner())
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN_OF_B + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));

    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void theScanAlwaysCarriesTheStoreOfTheSignedInPartnerNotOneFromTheRequest() throws Exception {
    // Partner A tries to pass itself off as store B: the body says B, the token is A's.
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(partner())
                .contentType(JSON)
                .content(
                    "{\"qrToken\": \"%s\", \"partnerId\": \"%s\"}"
                        .formatted(TOKEN_OF_B, storeB.id())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));

    // Partner B scans the same voucher: it is B's store that is sent.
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
  void aPartnerOfAnotherStoreCannotUseAnAdminEndpointToReachTheData() throws Exception {
    for (String path :
        List.of(
            "/admin/partners/" + storeB.id(),
            "/admin/partners",
            "/admin/rewards/" + onlyAtB,
            "/admin/rewards",
            "/admin/reward-removals",
            "/admin/staff")) {
      mvc.perform(get(path).with(partner())).andExpect(status().isForbidden());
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

    assertThat(checked).as("the partner endpoints that were looked at").isGreaterThanOrEqualTo(5);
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
