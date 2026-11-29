package ro.upb.traveler.tourist.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import ro.upb.traveler.tourist.rewards.ScanResult;
import ro.upb.traveler.tourist.rewards.VoucherScanException;
import ro.upb.traveler.tourist.rewards.VoucherScanException.Reason;
import ro.upb.traveler.tourist.rewards.VoucherScanService;

/** POST /internal/v1/vouchers/redeem: the answers of the controller for what the service says. */
@WebMvcTest(controllers = VouchersInternalController.class)
@AutoConfigureMockMvc(addFilters = false)
class VouchersInternalControllerTest {

  private static final UUID PARTNER = UUID.randomUUID();
  private static final UUID VOUCHER = UUID.randomUUID();
  private static final UUID REWARD = UUID.randomUUID();
  private static final String TOKEN = "TRVV1.AAAA.BBBB";

  @Autowired private MockMvc mvc;
  @MockitoBean private VoucherScanService scans;

  private org.springframework.test.web.servlet.ResultActions redeem(String body, String key)
      throws Exception {
    var request =
        post("/internal/v1/vouchers/redeem").contentType(MediaType.APPLICATION_JSON).content(body);
    if (key != null) {
      request.header("Idempotency-Key", key);
    }
    return mvc.perform(request);
  }

  private static String body() {
    return "{\"qrToken\":\"" + TOKEN + "\",\"partnerId\":\"" + PARTNER + "\"}";
  }

  @Test
  void aValidScanAnswers200WithTheResult() throws Exception {
    given(scans.redeem(TOKEN, PARTNER, "k1"))
        .willReturn(
            new ScanResult(
                VOUCHER,
                REWARD,
                "Free coffee",
                150,
                Instant.parse("2026-12-01T09:30:00Z"),
                Instant.parse("2026-12-05T14:02:11Z")));

    redeem(body(), "k1")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.voucherId").value(VOUCHER.toString()))
        .andExpect(jsonPath("$.rewardId").value(REWARD.toString()))
        .andExpect(jsonPath("$.rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.pointsSpent").value(150))
        .andExpect(jsonPath("$.issuedAt").value("2026-12-01T09:30:00Z"))
        .andExpect(jsonPath("$.usedAt").value("2026-12-05T14:02:11Z"));
    verify(scans).redeem(TOKEN, PARTNER, "k1");
  }

  @Test
  void aUsedVoucherAnswers409WithTheTimeItWasUsed() throws Exception {
    given(scans.redeem(eq(TOKEN), eq(PARTNER), any()))
        .willThrow(
            new VoucherScanException(Reason.VOUCHER_USED, Instant.parse("2026-12-05T14:02:11Z")));

    redeem(body(), null)
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VOUCHER_USED"))
        .andExpect(jsonPath("$.usedAt").value("2026-12-05T14:02:11Z"))
        .andExpect(jsonPath("$.expiresAt").doesNotExist());
  }

  @Test
  void anExpiredVoucherAnswers409WithItsExpiry() throws Exception {
    given(scans.redeem(eq(TOKEN), eq(PARTNER), any()))
        .willThrow(
            new VoucherScanException(
                Reason.VOUCHER_EXPIRED, Instant.parse("2026-12-31T00:00:00Z")));

    redeem(body(), null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VOUCHER_EXPIRED"))
        .andExpect(jsonPath("$.expiresAt").value("2026-12-31T00:00:00Z"))
        .andExpect(jsonPath("$.usedAt").doesNotExist());
  }

  @Test
  void anotherStoreAndAnInvalidTokenAnswer409WithTheirCode() throws Exception {
    given(scans.redeem(eq(TOKEN), eq(PARTNER), any()))
        .willThrow(new VoucherScanException(Reason.WRONG_STORE))
        .willThrow(new VoucherScanException(Reason.INVALID_VOUCHER));

    redeem(body(), null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"))
        .andExpect(jsonPath("$.usedAt").doesNotExist());
    redeem(body(), null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_VOUCHER"));
  }

  @Test
  void theAnswerNeverHoldsTheToken() throws Exception {
    given(scans.redeem(eq(TOKEN), eq(PARTNER), any()))
        .willThrow(new VoucherScanException(Reason.INVALID_VOUCHER));

    String answer = redeem(body(), null).andReturn().getResponse().getContentAsString();

    org.assertj.core.api.Assertions.assertThat(answer).doesNotContain(TOKEN);
  }

  @Test
  void aBlankTokenAnswers400InvalidRequest() throws Exception {
    redeem("{\"qrToken\":\"\",\"partnerId\":\"" + PARTNER + "\"}", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void aMissingPartnerAndABrokenBodyAnswer400InvalidRequest() throws Exception {
    redeem("{\"qrToken\":\"" + TOKEN + "\"}", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    redeem("{not json", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    redeem("{\"qrToken\":\"" + TOKEN + "\",\"partnerId\":\"nope\"}", null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void withoutASigningKeyTheAnswerIs503() throws Exception {
    given(scans.redeem(eq(TOKEN), eq(PARTNER), any()))
        .willThrow(
            new ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "not configured"));

    redeem(body(), null).andExpect(status().isServiceUnavailable());
  }
}
