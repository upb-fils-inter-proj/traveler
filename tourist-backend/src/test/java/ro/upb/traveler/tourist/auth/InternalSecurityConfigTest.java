package ro.upb.traveler.tourist.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internal.AppUsersInternalController;
import ro.upb.traveler.tourist.internal.StatusInternalController;
import ro.upb.traveler.tourist.internal.VouchersInternalController;
import ro.upb.traveler.tourist.rewards.VoucherScanService;

/** /internal/** accepts the service token of the admin backend and nothing else. */
@WebMvcTest(
    controllers = {
      StatusInternalController.class,
      VouchersInternalController.class,
      AppUsersInternalController.class,
      InternalSecurityConfigTest.ProbeController.class
    })
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  InternalSecurityConfigTest.TestKeys.class,
  InternalSecurityConfigTest.ProbeController.class
})
class InternalSecurityConfigTest {

  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final TestTokens USER = new TestTokens();

  @RestController
  static class ProbeController {
    @GetMapping("/probe")
    String probe() {
      return "ok";
    }
  }

  @TestConfiguration
  static class TestKeys {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return USER.decoder();
    }

    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }
  }

  @Autowired private MockMvc mvc;
  @MockitoBean private CurrentUserResolver resolver;
  @MockitoBean private VoucherScanService voucherScans;

  private static String bearer(String token) {
    return "Bearer " + token;
  }

  private static String serviceToken(String issuer, String audience, Instant expiresAt) {
    return SERVICE.token(issuer, List.of(audience), "service-account", expiresAt);
  }

  @Test
  void aServiceTokenOfTheAdminBackendPasses() throws Exception {
    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.service").value("tourist-backend"))
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void anOperationNobodyImplementedYetAnswers501ToAValidCaller() throws Exception {
    mvc.perform(
            post("/internal/v1/app-users/" + UUID.randomUUID() + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isNotImplemented());
  }

  @Test
  void noTokenIs401AsProblemDetail() throws Exception {
    mvc.perform(get("/internal/v1/status"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void aUserTokenIsRejected() throws Exception {
    mvc.perform(
            get("/internal/v1/status")
                .header(HttpHeaders.AUTHORIZATION, bearer(USER.token("some-user"))))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aServiceTokenOfAnotherAudienceIsRejected() throws Exception {
    String token =
        serviceToken(
            ServiceTokens.ISSUER, "traveler-tourist-backend", Instant.now().plusSeconds(300));

    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aServiceTokenOfAnotherIssuerIsRejected() throws Exception {
    String token =
        serviceToken(
            "https://auth.test/application/o/traveler-tourist-backend/",
            ServiceTokens.AUDIENCE,
            Instant.now().plusSeconds(300));

    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anExpiredServiceTokenIsRejected() throws Exception {
    String token =
        serviceToken(
            ServiceTokens.ISSUER, ServiceTokens.AUDIENCE, Instant.now().minusSeconds(3600));

    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenSignedWithAnotherKeyIsRejected() throws Exception {
    String token = new ServiceTokens().token();

    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aServiceTokenIsRejectedOnTheUserApi() throws Exception {
    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aUserTokenStillWorksOnTheUserApi() throws Exception {
    org.mockito.BDDMockito.given(resolver.resolve(TestTokens.ISSUER, "sub-1"))
        .willReturn(
            java.util.Optional.of(new CurrentUser(UUID.randomUUID(), AccountStatus.ACTIVE)));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(USER.token("sub-1"))))
        .andExpect(status().isOk());
  }
}
