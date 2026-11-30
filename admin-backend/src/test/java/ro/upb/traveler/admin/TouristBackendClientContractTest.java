package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.admin.touristclient.ApiClient;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.api.StatusApi;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.AppUserPage;
import ro.upb.traveler.admin.touristclient.model.AppUserSummary;
import ro.upb.traveler.admin.touristclient.model.DangerRequest;
import ro.upb.traveler.admin.touristclient.model.DangerResult;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;
import ro.upb.traveler.admin.touristclient.model.ServiceStatus;

/**
 * Consumer side of api/tourist-internal-api.yaml. The client is generated from the contract; the
 * calls it makes and the answers it is tested against must themselves be valid for the contract.
 */
@Tag("contract")
class TouristBackendClientContractTest {

  private static final String SPEC = "tourist-internal-api.yaml";
  private static final String BASE = "http://tourist-backend";
  private static final UUID ATTRACTION = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
  private static final UUID PARTNER = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
  private static final UUID USER = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");

  private static final String DANGER_REQUEST =
      "{\"dangerFlag\":true,\"dangerMessage\":\"Rockfall\",\"dangerRadiusM\":150}";
  private static final String DANGER_BODY = "{\"affectedTourists\":12,\"pointsAwarded\":120}";
  private static final String REDEEM_REQUEST =
      "{\"qrToken\":\"TRVV1.AAAA.BBBB\",\"partnerId\":\"" + PARTNER + "\"}";
  private static final String REDEEM_BODY =
      """
      {"voucherId":"4d3f1c2e-8f5a-4c1b-9a64-2f0f6a7b5e10",
        "rewardId":"9b2c7d3e-1f40-4a58-8c6d-3e5f7a9b1c20","rewardTitle":"Free coffee",
      "pointsSpent":150,"issuedAt":"2026-12-01T09:30:00Z","usedAt":"2026-12-05T14:02:11Z"}
      """;
  private static final String USER_BODY =
      """
      {"id":"%s","status":"%s","createdAt":"2026-11-02T08:15:00Z",
      "lastLoginAt":null,"firstName":"Ana","lastName":"Popescu",
      "phoneMasked":"+40 7** *** 123"}
      """;
  private static final String PAGE_BODY =
      "{\"items\":["
          + USER_BODY.formatted(USER, "active")
          + "],\"page\":0,\"size\":20,\"totalItems\":1,\"totalPages\":1}";

  private final OpenApiInteractionValidator validator =
      OpenApiInteractionValidator.createFor(SPEC).build();

  private MockRestServiceServer server;
  private ApiClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    server = MockRestServiceServer.bindTo(builder).build();
    client = new ApiClient(builder.build());
  }

  private void assertValid(Request request, int status, String body) {
    SimpleResponse.Builder response = SimpleResponse.Builder.status(status);
    if (body != null) {
      response
          .withContentType(
              status >= 400
                  ? MediaType.APPLICATION_PROBLEM_JSON_VALUE
                  : MediaType.APPLICATION_JSON_VALUE)
          .withBody(body);
    }
    ValidationReport report = validator.validate(request, response.build());
    assertThat(report.hasErrors()).as(report.toString()).isFalse();
  }

  @Test
  void clientCallsTheDocumentedStatusOperation() {
    String body = "{\"service\":\"tourist-backend\",\"status\":\"UP\"}";
    server
        .expect(requestTo(BASE + "/internal/v1/status"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    ServiceStatus status = new StatusApi(client).getStatus();

    assertThat(status.getService()).isEqualTo("tourist-backend");
    assertThat(status.getStatus()).isEqualTo(ServiceStatus.StatusEnum.UP);
    server.verify();
    assertValid(SimpleRequest.Builder.get("/internal/v1/status").build(), 200, body);
  }

  @Test
  void clientCallsTheDocumentedDangerOperation() {
    server
        .expect(requestTo(BASE + "/internal/v1/attractions/" + ATTRACTION + "/danger"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Idempotency-Key", "flag-1"))
        .andExpect(jsonPath("$.dangerFlag").value(true))
        .andExpect(jsonPath("$.dangerMessage").value("Rockfall"))
        .andExpect(jsonPath("$.dangerRadiusM").value(150))
        .andRespond(withSuccess(DANGER_BODY, MediaType.APPLICATION_JSON));

    DangerResult result =
        new AttractionsApi(client)
            .applyDangerFlag(
                ATTRACTION,
                new DangerRequest().dangerFlag(true).dangerMessage("Rockfall").dangerRadiusM(150),
                "flag-1");

    assertThat(result.getAffectedTourists()).isEqualTo(12);
    assertThat(result.getPointsAwarded()).isEqualTo(120);
    server.verify();
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/attractions/" + ATTRACTION + "/danger")
            .withContentType(MediaType.APPLICATION_JSON_VALUE)
            .withBody(DANGER_REQUEST)
            .build(),
        200,
        DANGER_BODY);
  }

  @Test
  void clientCallsTheDocumentedRedeemOperation() {
    server
        .expect(requestTo(BASE + "/internal/v1/vouchers/redeem"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json(REDEEM_REQUEST))
        .andRespond(withSuccess(REDEEM_BODY, MediaType.APPLICATION_JSON));

    RedeemResult result =
        new VouchersApi(client)
            .redeemVoucher(new RedeemRequest().qrToken("TRVV1.AAAA.BBBB").partnerId(PARTNER), null);

    assertThat(result.getRewardId())
        .isEqualTo(UUID.fromString("9b2c7d3e-1f40-4a58-8c6d-3e5f7a9b1c20"));
    assertThat(result.getRewardTitle()).isEqualTo("Free coffee");
    assertThat(result.getPointsSpent()).isEqualTo(150);
    assertThat(result.getUsedAt()).isEqualTo(OffsetDateTime.parse("2026-12-05T14:02:11Z"));
    server.verify();
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/vouchers/redeem")
            .withContentType(MediaType.APPLICATION_JSON_VALUE)
            .withBody(REDEEM_REQUEST)
            .build(),
        200,
        REDEEM_BODY);
  }

  @Test
  void aRejectedVoucherReachesTheCallerAsAConflictWithTheProblemCode() {
    String problem =
        "{\"type\":\"about:blank\",\"title\":\"Conflict\",\"status\":409,"
            + "\"code\":\"VOUCHER_USED\",\"detail\":\"The voucher was already used.\"}";
    server
        .expect(requestTo(BASE + "/internal/v1/vouchers/redeem"))
        .andRespond(
            withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem));

    assertThatThrownBy(() ->
            new VouchersApi(client)
                .redeemVoucher(new RedeemRequest().qrToken("t").partnerId(PARTNER), null))
        .isInstanceOfSatisfying(
            HttpClientErrorException.Conflict.class,
            e -> assertThat(e.getResponseBodyAsString()).contains("VOUCHER_USED"));
    for (String code :
        new String[] {"VOUCHER_USED", "VOUCHER_EXPIRED", "WRONG_STORE", "INVALID_VOUCHER"}) {
      assertValid(
          SimpleRequest.Builder.post("/internal/v1/vouchers/redeem")
              .withContentType(MediaType.APPLICATION_JSON_VALUE)
              .withBody(REDEEM_REQUEST)
              .build(),
          409,
          problem.replace("VOUCHER_USED", code));
    }
  }

  @Test
  void clientCallsTheDocumentedAppUserOperations() {
    server
        .expect(requestTo(BASE + "/internal/v1/app-users?query=ana&page=0&size=20"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(PAGE_BODY, MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(BASE + "/internal/v1/app-users/" + USER + "/deactivate"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(USER_BODY.formatted(USER, "deactivated"), MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(BASE + "/internal/v1/app-users/" + USER + "/reactivate"))
        .andExpect(method(HttpMethod.POST))
        .andRespond(withSuccess(USER_BODY.formatted(USER, "active"), MediaType.APPLICATION_JSON));

    AppUsersApi api = new AppUsersApi(client);
    AppUserPage page = api.listAppUsers("ana", 0, 20);
    AppUserSummary off = api.deactivateAppUser(USER, null);
    AppUserSummary on = api.reactivateAppUser(USER, null);

    assertThat(page.getItems()).hasSize(1);
    assertThat(page.getTotalItems()).isEqualTo(1);
    assertThat(page.getItems().get(0).getPhoneMasked()).isEqualTo("+40 7** *** 123");
    assertThat(page.getItems().get(0).getLastLoginAt()).isNull();
    assertThat(off.getStatus()).isEqualTo(AppUserSummary.StatusEnum.DEACTIVATED);
    assertThat(on.getStatus()).isEqualTo(AppUserSummary.StatusEnum.ACTIVE);
    server.verify();
    assertValid(
        SimpleRequest.Builder.get("/internal/v1/app-users")
            .withQueryParam("query", "ana")
            .withQueryParam("page", "0")
            .withQueryParam("size", "20")
            .build(),
        200,
        PAGE_BODY);
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/deactivate").build(),
        200,
        USER_BODY.formatted(USER, "deactivated"));
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/reactivate").build(),
        200,
        USER_BODY.formatted(USER, "active"));
  }

  @Test
  void aProblemWithAnUnknownCodeIsCaught() {
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/deactivate").build(),
            SimpleResponse.Builder.status(404)
                .withContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .withBody("{\"status\":404,\"code\":\"NOPE\"}")
                .build());

    assertThat(report.hasErrors()).isTrue();
  }
}
