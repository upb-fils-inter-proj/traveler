package ro.upb.traveler.admin.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;

class VoucherRedemptionServiceTest {

  private static final String TOKEN = "TRVV1.AAAAAAAA.BBBBBBBB";

  private final InMemoryRewardStore store = new InMemoryRewardStore();
  private final InMemoryAuditLog audit = new InMemoryAuditLog();
  private final VouchersApi tourist = mock(VouchersApi.class);
  private final VoucherRedemptionService service =
      new VoucherRedemptionService(store.partnerRepository, tourist, audit, new ObjectMapper());

  private final StaffUser ownerA = new StaffUser(UUID.randomUUID(), "a@example.ro", "partner");
  private final StaffUser ownerB = new StaffUser(UUID.randomUUID(), "b@example.ro", "partner");
  private Partner storeA;
  private Partner storeB;

  private final UUID voucher = UUID.randomUUID();
  private final UUID reward = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    storeA = store.addPartner(ownerA.id(), "Cafe A");
    storeB = store.addPartner(ownerB.id(), "Cafe B");
  }

  private RedeemResult used() {
    return new RedeemResult()
        .voucherId(voucher)
        .rewardId(reward)
        .rewardTitle("Free coffee")
        .pointsSpent(150)
        .issuedAt(OffsetDateTime.parse("2026-12-01T09:30:00Z"))
        .usedAt(OffsetDateTime.parse("2026-12-05T14:02:11Z"));
  }

  private static HttpClientErrorException conflict(String body) {
    return HttpClientErrorException.create(
        HttpStatus.CONFLICT,
        "Conflict",
        HttpHeaders.EMPTY,
        body.getBytes(StandardCharsets.UTF_8),
        StandardCharsets.UTF_8);
  }

  private static String problem(String code, String extra) {
    return "{\"type\":\"about:blank\",\"title\":\"Conflict\",\"status\":409,\"code\":\""
        + code
        + "\",\"detail\":\"d\""
        + extra
        + "}";
  }

  /** The next call of the tourist backend fails like this (also when it was stubbed before). */
  private void touristThrows(RuntimeException failure) {
    org.mockito.Mockito.doThrow(failure).when(tourist).redeemVoucher(any(), anyString());
  }

  private static ErrorResponseException error(Throwable t) {
    return (ErrorResponseException) t;
  }

  private static Object property(Throwable t, String name) {
    return error(t).getBody().getProperties().get(name);
  }

  // ---- success ----

  @Test
  void aValidScanForwardsTheTokenWithTheStoreOfThePartnerAndReturnsTheResult() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());

    RedeemResponse response = service.redeem(TOKEN, "scan-1", ownerA);

    assertThat(response)
        .isEqualTo(
            new RedeemResponse(
                voucher,
                "Free coffee",
                150,
                Instant.parse("2026-12-01T09:30:00Z"),
                Instant.parse("2026-12-05T14:02:11Z")));
    ArgumentCaptor<RedeemRequest> request = forClass(RedeemRequest.class);
    verify(tourist).redeemVoucher(request.capture(), org.mockito.ArgumentMatchers.eq("scan-1"));
    assertThat(request.getValue().getQrToken()).isEqualTo(TOKEN);
    assertThat(request.getValue().getPartnerId()).isEqualTo(storeA.id());
  }

  @Test
  void eachPartnerScansForItsOwnStore() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());

    service.redeem(TOKEN, "k1", ownerA);
    service.redeem(TOKEN, "k2", ownerB);

    ArgumentCaptor<RedeemRequest> request = forClass(RedeemRequest.class);
    verify(tourist, org.mockito.Mockito.times(2)).redeemVoucher(request.capture(), anyString());
    assertThat(request.getAllValues())
        .extracting(RedeemRequest::getPartnerId)
        .containsExactly(storeA.id(), storeB.id());
  }

  @Test
  void withoutAKeyANewOneIsMadeForEachScan() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());

    service.redeem(TOKEN, null, ownerA);
    service.redeem(TOKEN, null, ownerA);

    ArgumentCaptor<String> keys = forClass(String.class);
    verify(tourist, org.mockito.Mockito.times(2)).redeemVoucher(any(), keys.capture());
    assertThat(keys.getAllValues()).doesNotContainNull().doesNotHaveDuplicates();
    keys.getAllValues().forEach(key -> UUID.fromString(key));
  }

  @Test
  void aSuccessfulScanWritesTheAuditRowWithoutTheToken() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());

    service.redeem(TOKEN, "scan-1", ownerA);

    assertThat(audit.entries()).hasSize(1);
    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("voucher.redeem");
    assertThat(entry.actorStaffId()).isEqualTo(ownerA.id());
    assertThat(entry.entityType()).isEqualTo("voucher");
    assertThat(entry.entityId()).isEqualTo(voucher.toString());
    assertThat(entry.details())
        .containsOnlyKeys("voucherId", "rewardId", "partnerId")
        .containsEntry("voucherId", voucher.toString())
        .containsEntry("rewardId", reward.toString())
        .containsEntry("partnerId", storeA.id().toString());
    assertThat(entry.toString()).doesNotContain(TOKEN).doesNotContain("scan-1");
  }

  @Test
  void aFailingAuditWriteDoesNotTurnAUsedVoucherIntoAnError() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());
    AuditLog broken = mock(AuditLog.class);
    doThrow(new IllegalStateException("db down"))
        .when(broken)
        .record(any(), anyString(), anyString(), anyString(), any());
    VoucherRedemptionService withBrokenAudit =
        new VoucherRedemptionService(store.partnerRepository, tourist, broken, new ObjectMapper());

    assertThat(withBrokenAudit.redeem(TOKEN, "k", ownerA).voucherId()).isEqualTo(voucher);
  }

  // ---- refusals of the tourist backend ----

  @Test
  void aUsedVoucherIs409WithTheTimeItWasUsed() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(conflict(problem("VOUCHER_USED", ",\"usedAt\":\"2026-12-05T14:02:11Z\"")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
        .satisfies(t -> {
          assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(property(t, "code")).isEqualTo("VOUCHER_USED");
          assertThat(property(t, "usedAt")).isEqualTo(Instant.parse("2026-12-05T14:02:11Z"));
          assertThat(property(t, "expiresAt")).isNull();
        });
  }

  @Test
  void anExpiredVoucherIs409WithItsExpiry() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(conflict(problem("VOUCHER_EXPIRED", ",\"expiresAt\":\"2026-12-31T00:00:00Z\"")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
        .satisfies(t -> {
          assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(property(t, "code")).isEqualTo("VOUCHER_EXPIRED");
          assertThat(property(t, "expiresAt")).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
          assertThat(property(t, "usedAt")).isNull();
        });
  }

  @Test
  void anotherStoreAndAnInvalidVoucherAreEach409WithTheirCode() {
    for (String code : new String[] {"WRONG_STORE", "INVALID_VOUCHER"}) {
      touristThrows(conflict(problem(code, "")));

      assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
          .satisfies(t -> {
            assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(property(t, "code")).isEqualTo(code);
            assertThat(error(t).getBody().getDetail()).isNotBlank().doesNotContain(TOKEN);
          });
    }
  }

  @Test
  void aTimeFieldThatIsNotATimeIsLeftOut() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(conflict(problem("VOUCHER_USED", ",\"usedAt\":\"yesterday\"")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
        .satisfies(t -> {
          assertThat(property(t, "code")).isEqualTo("VOUCHER_USED");
          assertThat(property(t, "usedAt")).isNull();
        });
  }

  @Test
  void aRefusalWritesNoAuditRow() {
    when(tourist.redeemVoucher(any(), anyString())).thenThrow(conflict(problem("WRONG_STORE", "")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
        .isInstanceOf(ErrorResponseException.class);

    assertThat(audit.entries()).isEmpty();
  }

  // ---- the tourist backend is not usable ----

  private void assertUnavailable(Throwable t) {
    assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
    assertThat(property(t, "code")).isEqualTo("TOURIST_BACKEND_UNAVAILABLE");
    assertThat(error(t).getBody().getDetail()).doesNotContain(TOKEN);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aTimeoutIs502() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(
            new ResourceAccessException(
                "I/O error on POST request", new SocketTimeoutException("Read timed out")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA)).satisfies(this::assertUnavailable);
  }

  @Test
  void aConnectionErrorIs502() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(
            new ResourceAccessException(
                "I/O error", new java.net.ConnectException("Connection refused")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA)).satisfies(this::assertUnavailable);
  }

  @Test
  void anOpenCircuitBreakerIs502WithTheContractCode() {
    when(tourist.redeemVoucher(any(), anyString()))
        .thenThrow(
            CallNotPermittedException.createCallNotPermittedException(
                CircuitBreaker.ofDefaults("touristBackend")));

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA)).satisfies(this::assertUnavailable);
  }

  @Test
  void aServerErrorAnUnauthorizedAndAnUnexpectedStatusAreEach502() {
    for (RuntimeException failure :
        new RuntimeException[] {
          HttpServerErrorException.create(
              HttpStatus.INTERNAL_SERVER_ERROR, "Error", HttpHeaders.EMPTY, new byte[0], null),
          HttpServerErrorException.create(
              HttpStatus.SERVICE_UNAVAILABLE, "Down", HttpHeaders.EMPTY, new byte[0], null),
          HttpClientErrorException.create(
              HttpStatus.UNAUTHORIZED, "No", HttpHeaders.EMPTY, new byte[0], null),
          HttpClientErrorException.create(
              HttpStatus.BAD_REQUEST,
              "Bad",
              HttpHeaders.EMPTY,
              "{\"code\":\"INVALID_REQUEST\"}".getBytes(StandardCharsets.UTF_8),
              StandardCharsets.UTF_8)
        }) {
      touristThrows(failure);

      assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
          .satisfies(this::assertUnavailable);
    }
  }

  @Test
  void aConflictWithAnUnknownCodeOrAnUnreadableBodyIs502() {
    for (String body : new String[] {problem("SOMETHING_NEW", ""), "not json", "", "[]"}) {
      touristThrows(conflict(body));

      assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
          .satisfies(this::assertUnavailable);
    }
  }

  @Test
  void anAnswerWithoutAResultIs502() {
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(null);

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA)).satisfies(this::assertUnavailable);
  }

  // ---- the store ----

  @Test
  void anAccountWithoutAStoreIs403NoStoreAndTheTouristBackendIsNotCalled() {
    StaffUser nobody = new StaffUser(UUID.randomUUID(), "none@example.ro", "partner");

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", nobody))
        .satisfies(t -> {
          assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
          assertThat(property(t, "code")).isEqualTo("NO_STORE");
        });

    verifyNoInteractions(tourist);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aDeactivatedStoreCannotScanAndTheTouristBackendIsNotCalled() {
    store.partnerRepository.updateStatus(storeA.id(), Partner.DEACTIVATED);

    assertThatThrownBy(() -> service.redeem(TOKEN, "k", ownerA))
        .satisfies(t -> {
          assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(property(t, "code")).isEqualTo("STORE_DEACTIVATED");
        });

    verifyNoInteractions(tourist);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aStoreThatIsActivatedAgainCanScanAgain() {
    store.partnerRepository.updateStatus(storeA.id(), Partner.DEACTIVATED);
    store.partnerRepository.updateStatus(storeA.id(), Partner.ACTIVE);
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used());

    assertThat(service.redeem(TOKEN, "k", ownerA).voucherId()).isEqualTo(voucher);
  }

  @Test
  void theInputNeverPrintsTheToken() {
    assertThat(new RedeemInput(TOKEN).toString()).doesNotContain(TOKEN);
    assertThat(Map.of("input", new RedeemInput(TOKEN)).toString()).doesNotContain(TOKEN);
  }
}
