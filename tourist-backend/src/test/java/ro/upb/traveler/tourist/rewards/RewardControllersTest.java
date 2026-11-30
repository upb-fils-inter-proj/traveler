package ro.upb.traveler.tourist.rewards;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/** GET /rewards, POST /vouchers and GET /me/vouchers: status codes, JSON and errors. */
@WebMvcTest(controllers = {RewardController.class, VoucherController.class})
@AutoConfigureMockMvc(addFilters = false)
@Import({RewardExceptionHandler.class, VoucherService.class, RewardControllersTest.TestBeans.class})
class RewardControllersTest {

  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
  private static final UUID USER = UUID.randomUUID();
  private static final CurrentUser SIGNED_IN = new CurrentUser(USER, AccountStatus.ACTIVE);
  // AccountStatusFilter.CURRENT_USER, the request attribute the argument resolver reads.
  private static final String CURRENT_USER =
      "ro.upb.traveler.tourist.auth.AccountStatusFilter.CURRENT_USER";

  @TestConfiguration
  static class TestBeans {
    @Bean
    VoucherSigner voucherSigner() {
      return new VoucherSigner(RewardFixtures.newKeyPair().getPrivate());
    }

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private VoucherSigner signer;
  @MockitoBean private RewardService rewards;
  @MockitoBean private RedemptionService redemptions;
  @MockitoBean private VoucherRepository voucherRepository;

  /** The sign-in is tested in SecurityConfigTest and the ITs; here every request is USER. */
  private static MockHttpServletRequestBuilder get(String path) {
    return MockMvcRequestBuilders.get(path).requestAttr(CURRENT_USER, SIGNED_IN);
  }

  private static MockHttpServletRequestBuilder post(String path) {
    return MockMvcRequestBuilders.post(path).requestAttr(CURRENT_USER, SIGNED_IN);
  }

  private final UUID rewardId = UUID.randomUUID();
  private final RewardLocation central = RewardFixtures.store(RewardFixtures.CENTRAL, "Central");

  private Voucher voucher(Instant issuedAt, Instant expiresAt, Instant usedAt) {
    return new Voucher(
        UUID.randomUUID(),
        USER,
        rewardId,
        central.partnerId(),
        new byte[32],
        150,
        issuedAt,
        expiresAt,
        usedAt,
        "Coffee",
        "Central",
        "Strada Central 1, Brasov");
  }

  @Test
  void theRewardListIsAnsweredWithBalanceAndAffordability() throws Exception {
    given(rewards.list(USER))
        .willReturn(
            new RewardsDto(
                100,
                List.of(
                    RewardDto.of(RewardFixtures.reward(rewardId, "Coffee", 150, central), 100))));

    mvc.perform(get("/rewards"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pointsBalance").value(100))
        .andExpect(jsonPath("$.rewards[0].title").value("Coffee"))
        .andExpect(jsonPath("$.rewards[0].pointCost").value(150))
        .andExpect(jsonPath("$.rewards[0].affordable").value(false))
        .andExpect(jsonPath("$.rewards[0].missingPoints").value(50))
        .andExpect(jsonPath("$.rewards[0].locations[0].name").value("Central"))
        .andExpect(jsonPath("$.rewards[0].locations[0].location.lat").value(45.64));
  }

  @Test
  void whenTheRewardsAreNotAvailableTheAnswerIs503() throws Exception {
    given(rewards.list(USER)).willThrow(new RewardsUnavailableException(null));

    mvc.perform(get("/rewards")).andExpect(status().isServiceUnavailable());
  }

  @Test
  void aRedemptionAnswers201WithTheVoucherAndTheQrToken() throws Exception {
    Voucher v = voucher(NOW, NOW.plusSeconds(86400), null);
    given(redemptions.redeem(eq(USER), eq(new RedeemRequest(rewardId, null)), eq("k1")))
        .willReturn(new Redemption(v, 50, false));

    mvc.perform(
            post("/vouchers")
                .header("Idempotency-Key", "k1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rewardId\":\"" + rewardId + "\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().doesNotExist("Idempotent-Replayed"))
        .andExpect(jsonPath("$.id").value(v.id().toString()))
        .andExpect(jsonPath("$.rewardTitle").value("Coffee"))
        .andExpect(jsonPath("$.store.name").value("Central"))
        .andExpect(jsonPath("$.status").value("issued"))
        .andExpect(jsonPath("$.expiresAt").value("2026-12-15T10:00:00Z"))
        .andExpect(jsonPath("$.qrToken").value(signer.token(v.id(), v.partnerId(), v.expiresAt())))
        .andExpect(jsonPath("$.pointsBalance").value(50))
        .andExpect(jsonPath("$.usedAt").doesNotExist())
        .andExpect(jsonPath("$.userId").doesNotExist());
  }

  @Test
  void aRetryAnswers201AgainAndSaysSo() throws Exception {
    given(redemptions.redeem(eq(USER), any(), eq("k1")))
        .willReturn(new Redemption(voucher(NOW, NOW.plusSeconds(60), null), 0, true));

    mvc.perform(
            post("/vouchers")
                .header("Idempotency-Key", "k1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rewardId\":\"" + rewardId + "\"}"))
        .andExpect(status().isCreated())
        .andExpect(header().string("Idempotent-Replayed", "true"));
  }

  @Test
  void notEnoughPointsAnswer409WithTheMissingPoints() throws Exception {
    given(redemptions.redeem(eq(USER), any(), any()))
        .willThrow(
            new RedemptionException(
                RedemptionError.NOT_ENOUGH_POINTS,
                Map.of("pointCost", 150, "pointsBalance", 100, "missingPoints", 50)));

    mvc.perform(
            post("/vouchers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rewardId\":\"" + rewardId + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ENOUGH_POINTS"))
        .andExpect(jsonPath("$.missingPoints").value(50))
        .andExpect(jsonPath("$.pointsBalance").value(100))
        .andExpect(jsonPath("$.detail").exists());
  }

  @Test
  void anUnavailableRewardAnswers409() throws Exception {
    given(redemptions.redeem(eq(USER), any(), any()))
        .willThrow(new RedemptionException(RedemptionError.REWARD_UNAVAILABLE));

    mvc.perform(
            post("/vouchers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rewardId\":\"" + rewardId + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REWARD_UNAVAILABLE"));
  }

  @Test
  void aMissingPartnerIdAnswers400AndAnUnconfiguredKeyAnswers503() throws Exception {
    given(redemptions.redeem(eq(USER), any(), any()))
        .willThrow(new RedemptionException(RedemptionError.PARTNER_REQUIRED))
        .willThrow(new RedemptionException(RedemptionError.VOUCHERS_NOT_CONFIGURED));

    for (int status : new int[] {400, 503}) {
      mvc.perform(
              post("/vouchers")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"rewardId\":\"" + rewardId + "\"}"))
          .andExpect(status().is(status));
    }
  }

  @Test
  void aBodyThatIsNotValidAnswers400() throws Exception {
    given(redemptions.redeem(eq(USER), any(), any()))
        .willThrow(new InvalidRewardRequestException("rewardId is required"));

    mvc.perform(post("/vouchers").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("rewardId is required"));
    mvc.perform(
            post("/vouchers")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"rewardId\":\"not-a-uuid\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void theVoucherListShowsTheQrTokenOnlyForIssuedVouchers() throws Exception {
    Voucher issued = voucher(NOW.minusSeconds(10), NOW.plusSeconds(1000), null);
    Voucher used = voucher(NOW.minusSeconds(20), NOW.plusSeconds(1000), NOW.minusSeconds(5));
    Voucher expired = voucher(NOW.minusSeconds(30), NOW.minusSeconds(1), null);
    given(voucherRepository.findByUser(USER)).willReturn(List.of(issued, used, expired));

    mvc.perform(get("/me/vouchers"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("issued"))
        .andExpect(
            jsonPath("$[0].qrToken")
                .value(signer.token(issued.id(), issued.partnerId(), issued.expiresAt())))
        .andExpect(jsonPath("$[1].status").value("used"))
        .andExpect(jsonPath("$[1].qrToken").doesNotExist())
        .andExpect(jsonPath("$[1].usedAt").value("2026-12-14T09:59:55Z"))
        .andExpect(jsonPath("$[2].status").value("expired"))
        .andExpect(jsonPath("$[2].qrToken").doesNotExist())
        .andExpect(jsonPath("$[0].pointsBalance").doesNotExist());
  }
}
