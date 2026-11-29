package ro.upb.traveler.tourist.rewards;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.FeatureFlagService;
import ro.upb.traveler.tourist.features.FeaturesWebConfig;
import ro.upb.traveler.tourist.features.InMemoryFeatureFlags;

/** The marketplace endpoints answer 503 FEATURE_UNAVAILABLE while their feature is off. */
@WebMvcTest(controllers = {RewardController.class, VoucherController.class})
@AutoConfigureMockMvc(addFilters = false)
@Import({
  RewardExceptionHandler.class,
  VoucherService.class,
  FeaturesWebConfig.class,
  FeatureGatedRewardsTest.TestBeans.class
})
class FeatureGatedRewardsTest {

  private static final UUID USER = UUID.randomUUID();
  private static final CurrentUser SIGNED_IN = new CurrentUser(USER, AccountStatus.ACTIVE);
  private static final String CURRENT_USER =
      "ro.upb.traveler.tourist.auth.AccountStatusFilter.CURRENT_USER";

  @TestConfiguration
  static class TestBeans {
    @Bean
    InMemoryFeatureFlags table() {
      return new InMemoryFeatureFlags();
    }

    @Bean
    FeatureFlagService flags(InMemoryFeatureFlags table) {
      return new FeatureFlagService(table, Clock.systemUTC(), Duration.ZERO);
    }

    @Bean
    VoucherSigner voucherSigner() {
      return new VoucherSigner(RewardFixtures.newKeyPair().getPrivate());
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @MockitoBean private RewardService rewards;
  @MockitoBean private RedemptionService redemptions;
  @MockitoBean private VoucherRepository voucherRepository;
  @MockitoBean private VoucherService vouchers;

  @BeforeEach
  void everythingOn() {
    table.clear();
    given(rewards.list(USER)).willReturn(new RewardsDto(0, List.of()));
    given(vouchers.list(USER)).willReturn(List.of());
  }

  private static MockHttpServletRequestBuilder get(String path) {
    return MockMvcRequestBuilders.get(path).requestAttr(CURRENT_USER, SIGNED_IN);
  }

  private static MockHttpServletRequestBuilder redeem() {
    return MockMvcRequestBuilders.post("/vouchers")
        .requestAttr(CURRENT_USER, SIGNED_IN)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"rewardId\":\"" + UUID.randomUUID() + "\"}");
  }

  @Test
  void withMarketplaceOffPostVouchersAnswers503FeatureUnavailable() throws Exception {
    table.with("marketplace", false, "unavailable: admin backend");

    mvc.perform(redeem())
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Content-Type", "application/problem+json"))
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("marketplace"))
        .andExpect(jsonPath("$.status").value(503));

    // The request never reached the redemption.
    verifyNoInteractions(redemptions);
  }

  @Test
  void withMarketplaceOffTheRewardListAnswers503Too() throws Exception {
    table.with("marketplace", false, "manual: maintenance");

    mvc.perform(get("/rewards"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"));

    verifyNoInteractions(rewards);
  }

  @Test
  void withVouchersOffOnlyTheVoucherListIsClosed() throws Exception {
    table.with("vouchers", false, "manual: maintenance");

    mvc.perform(get("/me/vouchers"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("vouchers"));
    mvc.perform(get("/rewards")).andExpect(status().isOk());
  }

  @Test
  void withEverythingOnTheEndpointsWork() throws Exception {
    mvc.perform(get("/rewards")).andExpect(status().isOk());
    mvc.perform(get("/me/vouchers")).andExpect(status().isOk());
  }

  @Test
  void anotherFeatureBeingOffDoesNotCloseTheMarketplace() throws Exception {
    table.with("profile", false, "unavailable: sms provider");
    table.with("checkin", false, "manual: maintenance");

    mvc.perform(get("/rewards")).andExpect(status().isOk());
  }
}
