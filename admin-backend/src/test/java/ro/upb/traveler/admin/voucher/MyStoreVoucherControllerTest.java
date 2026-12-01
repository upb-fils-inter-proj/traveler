package ro.upb.traveler.admin.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;

/** POST /admin/my-store/vouchers/redeem: roles, validation and the answers. */
@WebMvcTest(controllers = MyStoreVoucherController.class)
@Import({SecurityConfig.class, VoucherRedemptionService.class, AdminTestBeans.class})
class MyStoreVoucherControllerTest {

  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String TOKEN = "TRVV1.AAAAAAAA.BBBBBBBB";
  private static final String PATH = "/admin/my-store/vouchers/redeem";

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryAuditLog audit;
  @Autowired private VouchersApi tourist;

  private Partner mine;
  private Partner other;
  private final UUID voucher = UUID.randomUUID();
  private final UUID reward = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    store.reset();
    audit.reset();
    reset(tourist);
    mine = store.addPartner(InMemoryStaffRepository.PARTNER.id(), "Cafe Mine");
    other = store.addPartner(UUID.randomUUID(), "Cafe Other");
  }

  private static String body(String token) {
    return "{\"qrToken\": \"" + token + "\"}";
  }

  private void touristAnswersUsed() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenReturn(
            new RedeemResult()
                .voucherId(voucher)
                .rewardId(reward)
                .rewardTitle("Free coffee")
                .pointsSpent(150)
                .issuedAt(OffsetDateTime.parse("2026-12-01T09:30:00Z"))
                .usedAt(OffsetDateTime.parse("2026-12-05T14:02:11Z")));
  }

  private static HttpClientErrorException conflict(String code, String extra) {
    String body = "{\"status\":409,\"code\":\"" + code + "\"" + extra + "}";
    return HttpClientErrorException.create(
        HttpStatus.CONFLICT,
        "Conflict",
        HttpHeaders.EMPTY,
        body.getBytes(StandardCharsets.UTF_8),
        StandardCharsets.UTF_8);
  }

  @Test
  void aPartnerScansAValidVoucher() throws Exception {
    touristAnswersUsed();

    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.voucherId").value(voucher.toString()))
        .andExpect(jsonPath("$.rewardTitle").value("Free coffee"))
        .andExpect(jsonPath("$.pointsSpent").value(150))
        .andExpect(jsonPath("$.issuedAt").value("2026-12-01T09:30:00Z"))
        .andExpect(jsonPath("$.usedAt").value("2026-12-05T14:02:11Z"))
        .andExpect(jsonPath("$.rewardId").doesNotExist());

    ArgumentCaptor<RedeemRequest> request = ArgumentCaptor.forClass(RedeemRequest.class);
    verify(tourist).redeemVoucher(request.capture(), anyString());
    assertThat(request.getValue().getQrToken()).isEqualTo(TOKEN);
    assertThat(request.getValue().getPartnerId()).isEqualTo(mine.id());
    assertThat(audit.last().action()).isEqualTo("voucher.redeem");
  }

  @Test
  void theStoreInTheBodyIsIgnoredTheStoreOfTheTokenIsUsed() throws Exception {
    touristAnswersUsed();

    mvc.perform(
            post(PATH)
                .with(partner())
                .contentType(JSON)
                .content(
                    "{\"qrToken\": \"%s\", \"partnerId\": \"%s\", \"storeId\": \"%s\"}"
                        .formatted(TOKEN, other.id(), other.id())))
        .andExpect(status().isOk());

    ArgumentCaptor<RedeemRequest> request = ArgumentCaptor.forClass(RedeemRequest.class);
    verify(tourist).redeemVoucher(request.capture(), anyString());
    assertThat(request.getValue().getPartnerId()).isEqualTo(mine.id());
    assertThat(audit.last().details()).containsEntry("partnerId", mine.id().toString());
  }

  @Test
  void theIdempotencyKeyOfTheCallerIsForwarded() throws Exception {
    touristAnswersUsed();

    mvc.perform(
            post(PATH)
                .with(partner())
                .header("Idempotency-Key", "scan-42")
                .contentType(JSON)
                .content(body(TOKEN)))
        .andExpect(status().isOk());

    verify(tourist).redeemVoucher(any(), eq("scan-42"));
  }

  @Test
  void anIdempotencyKeyThatIsBlankOrTooLongIs400() throws Exception {
    for (String key : List.of(" ", "k".repeat(101))) {
      mvc.perform(
              post(PATH)
                  .with(partner())
                  .header("Idempotency-Key", key)
                  .contentType(JSON)
                  .content(body(TOKEN)))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
    }
    verifyNoInteractions(tourist);
  }

  @Test
  void onlyPartnersMayScan() throws Exception {
    mvc.perform(post(PATH).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(cityAdmin(), travelerAdmin())) {
      mvc.perform(post(PATH).with(who).contentType(JSON).content(body(TOKEN)))
          .andExpect(status().isForbidden());
    }
    verifyNoInteractions(tourist);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void onlyPostIsAllowed() throws Exception {
    mvc.perform(get(PATH).with(partner())).andExpect(status().isMethodNotAllowed());
  }

  @Test
  void aMissingBlankOrTooLongTokenIs400AndTheTouristBackendIsNotCalled() throws Exception {
    for (String body :
        List.of("{}", "{\"qrToken\": null}", "{\"qrToken\": \"  \"}", body("x".repeat(513)))) {
      mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(tourist);
  }

  @Test
  void eachRefusalOfTheTouristBackendIs409WithItsCode() throws Exception {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(conflict("VOUCHER_USED", ",\"usedAt\":\"2026-12-05T14:02:11Z\""))
        .thenThrow(conflict("VOUCHER_EXPIRED", ",\"expiresAt\":\"2026-12-31T00:00:00Z\""))
        .thenThrow(conflict("WRONG_STORE", ""))
        .thenThrow(conflict("INVALID_VOUCHER", ""));

    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VOUCHER_USED"))
        .andExpect(jsonPath("$.usedAt").value("2026-12-05T14:02:11Z"))
        .andExpect(jsonPath("$.detail").value("This voucher was already used."));
    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VOUCHER_EXPIRED"))
        .andExpect(jsonPath("$.expiresAt").value("2026-12-31T00:00:00Z"));
    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));
    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_VOUCHER"))
        .andExpect(content().string(not(containsString(TOKEN))));
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aSlowOrDownTouristBackendIs502() throws Exception {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(
            new ResourceAccessException("timeout", new SocketTimeoutException("Read timed out")));

    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("TOURIST_BACKEND_UNAVAILABLE"))
        .andExpect(content().string(not(containsString(TOKEN))));
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aPartnerWithoutAStoreIs403NoStore() throws Exception {
    store.reset();

    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("NO_STORE"));
    verifyNoInteractions(tourist);
  }

  @Test
  void aPartnerWhoseStoreIsDeactivatedIs409StoreDeactivated() throws Exception {
    store.partnerRepository.updateStatus(mine.id(), Partner.DEACTIVATED);

    mvc.perform(post(PATH).with(partner()).contentType(JSON).content(body(TOKEN)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STORE_DEACTIVATED"));
    verifyNoInteractions(tourist);
    assertThat(audit.entries()).isEmpty();
  }
}
