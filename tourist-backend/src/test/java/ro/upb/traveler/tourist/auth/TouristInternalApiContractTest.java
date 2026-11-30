package ro.upb.traveler.tourist.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import ro.upb.traveler.tourist.account.AccountService;
import ro.upb.traveler.tourist.internal.AppUsersInternalController;
import ro.upb.traveler.tourist.internal.AttractionsInternalController;
import ro.upb.traveler.tourist.internal.StatusInternalController;
import ro.upb.traveler.tourist.internal.VouchersInternalController;
import ro.upb.traveler.tourist.rewards.VoucherScanService;

/**
 * Provider side of api/tourist-internal-api.yaml: the controllers map every operation of the
 * contract, what is implemented answers as the contract says, and a request and an answer for each
 * operation (the examples a story starts from) are valid for the contract.
 */
@Tag("contract")
@WebMvcTest(
    controllers = {
      StatusInternalController.class,
      AttractionsInternalController.class,
      VouchersInternalController.class,
      AppUsersInternalController.class
    })
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  TouristInternalApiContractTest.TestKeys.class
})
class TouristInternalApiContractTest {

  private static final String SPEC = "tourist-internal-api.yaml";
  private static final ServiceTokens SERVICE = new ServiceTokens();

  @TestConfiguration
  static class TestKeys {
    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }

    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return token -> {
        throw new org.springframework.security.oauth2.jwt.BadJwtException("not used");
      };
    }
  }

  private static final String ATTRACTION = "0f8fad5b-d9cb-469f-a165-70867728950e";
  private static final String PARTNER = "6ba7b810-9dad-11d1-80b4-00c04fd430c8";
  private static final String USER = "0f8fad5b-d9cb-469f-a165-70867728950e";

  private static final String USER_BODY =
      """
      {"id":"%s","status":"%s","createdAt":"2026-11-02T08:15:00Z",
      "lastLoginAt":"2026-12-05T13:40:12Z","firstName":"Ana","lastName":"Popescu",
      "phoneMasked":"+40 7** *** 123"}
      """;

  private final OpenApiInteractionValidator validator =
      OpenApiInteractionValidator.createFor(SPEC).build();

  @Autowired private MockMvc mvc;
  @Autowired private RequestMappingHandlerMapping handlerMapping;
  @MockitoBean private CurrentUserResolver resolver;
  @MockitoBean private VoucherScanService voucherScans;
  @MockitoBean private AccountService accountService;
  @MockitoBean private ro.upb.traveler.tourist.danger.DangerService danger;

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
  void theControllersMapEveryOperationOfTheContract() {
    Set<String> mapped =
        handlerMapping.getHandlerMethods().keySet().stream()
            .filter(info -> info.getPathPatternsCondition() != null)
            .flatMap(info ->
                info.getPathPatternsCondition().getPatternValues().stream()
                    .flatMap(path ->
                        info.getMethodsCondition().getMethods().stream()
                            .map(method -> method + " " + path)))
            .filter(operation -> operation.contains("/internal/"))
            .collect(Collectors.toCollection(TreeSet::new));

    assertThat(mapped)
        .containsExactlyInAnyOrder(
            "GET /internal/v1/status",
            "POST /internal/v1/attractions/{id}/danger",
            "POST /internal/v1/vouchers/redeem",
            "GET /internal/v1/app-users",
            "POST /internal/v1/app-users/{id}/deactivate",
            "POST /internal/v1/app-users/{id}/reactivate");
  }

  @Test
  void statusAnswerMatchesTheContract() throws Exception {
    String body =
        mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertValid(SimpleRequest.Builder.get("/internal/v1/status").build(), 200, body);
  }

  @Test
  void dangerExamplesMatchTheContract() {
    String path = "/internal/v1/attractions/" + ATTRACTION + "/danger";
    String request = "{\"dangerFlag\":true,\"dangerMessage\":\"Rockfall\",\"dangerRadiusM\":150}";
    Request post =
        SimpleRequest.Builder.post(path)
            .withContentType(MediaType.APPLICATION_JSON_VALUE)
            .withBody(request)
            .build();

    assertValid(post, 200, "{\"affectedTourists\":12,\"pointsAwarded\":120}");
    assertValid(post, 404, problem(404, "Not Found", "ATTRACTION_NOT_FOUND"));
    assertValid(
        SimpleRequest.Builder.post(path)
            .withContentType(MediaType.APPLICATION_JSON_VALUE)
            .withHeader("Idempotency-Key", "d1")
            .withBody("{\"dangerFlag\":false,\"dangerMessage\":null,\"dangerRadiusM\":100}")
            .build(),
        200,
        "{\"affectedTourists\":0,\"pointsAwarded\":0}");
  }

  @Test
  void aDangerRequestWithoutTheRadiusIsInvalid() {
    ValidationReport report =
        validator.validateRequest(
            SimpleRequest.Builder.post("/internal/v1/attractions/" + ATTRACTION + "/danger")
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"dangerFlag\":true}")
                .build());

    assertThat(report.hasErrors()).isTrue();
  }

  @Test
  void redeemExamplesMatchTheContract() {
    Request post =
        SimpleRequest.Builder.post("/internal/v1/vouchers/redeem")
            .withContentType(MediaType.APPLICATION_JSON_VALUE)
            .withBody("{\"qrToken\":\"TRVV1.AAAA.BBBB\",\"partnerId\":\"" + PARTNER + "\"}")
            .build();

    assertValid(
        post,
        200,
        """
        {"voucherId":"4d3f1c2e-8f5a-4c1b-9a64-2f0f6a7b5e10",
        "rewardId":"9b2c7d3e-1f40-4a58-8c6d-3e5f7a9b1c20","rewardTitle":"Free coffee",
        "pointsSpent":150,"issuedAt":"2026-12-01T09:30:00Z","usedAt":"2026-12-05T14:02:11Z"}
        """);
    for (String code :
        new String[] {"VOUCHER_USED", "VOUCHER_EXPIRED", "WRONG_STORE", "INVALID_VOUCHER"}) {
      assertValid(post, 409, problem(409, "Conflict", code));
    }
    assertValid(
        post,
        409,
        problem(409, "Conflict", "VOUCHER_USED")
            .replace("}", ",\"usedAt\":\"2026-12-05T14:02:11Z\"}"));
    assertValid(
        post,
        409,
        problem(409, "Conflict", "VOUCHER_EXPIRED")
            .replace("}", ",\"expiresAt\":\"2026-12-31T00:00:00Z\"}"));
  }

  @Test
  void aProblemWithAnUnknownCodeIsInvalid() {
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.post("/internal/v1/vouchers/redeem")
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"qrToken\":\"t\",\"partnerId\":\"" + PARTNER + "\"}")
                .build(),
            SimpleResponse.Builder.status(409)
                .withContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .withBody(problem(409, "Conflict", "SOMETHING_ELSE"))
                .build());

    assertThat(report.hasErrors()).isTrue();
  }

  @Test
  void appUserExamplesMatchTheContract() {
    assertValid(
        SimpleRequest.Builder.get("/internal/v1/app-users")
            .withQueryParam("query", "ana")
            .withQueryParam("page", "0")
            .withQueryParam("size", "20")
            .build(),
        200,
        "{\"items\":["
            + USER_BODY.formatted(USER, "active")
            + "],\"page\":0,\"size\":20,\"totalItems\":1,\"totalPages\":1}");
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/deactivate").build(),
        200,
        USER_BODY.formatted(USER, "deactivated"));
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/reactivate").build(),
        200,
        USER_BODY.formatted(USER, "active"));
    assertValid(
        SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/deactivate").build(),
        404,
        problem(404, "Not Found", "APP_USER_NOT_FOUND"));
  }

  @Test
  void anAccountPageWithAnEmailIsInvalid() {
    String withEmail =
        USER_BODY
            .formatted(USER, "active")
            .replace("\"firstName\"", "\"email\":\"a@b.ro\",\"firstName\"");

    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.post("/internal/v1/app-users/" + USER + "/deactivate").build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(withEmail)
                .build());

    assertThat(report.hasErrors()).isTrue();
  }

  private static String problem(int status, String title, String code) {
    return "{\"type\":\"about:blank\",\"title\":\"%s\",\"status\":%d,\"code\":\"%s\",\"detail\":\"d\"}"
        .formatted(title, status, code);
  }
}
