package ro.upb.traveler.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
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
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.security.InternalJwtDecoder;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.ServiceTokens;

/**
 * /internal/** accepts the service token of the tourist backend and nothing else, with real signed
 * tokens. Both decoders are replaced by ones with a generated key.
 */
@WebMvcTest(InternalApiController.class)
@Import({
  SecurityConfig.class,
  InboxService.class,
  TouristIdentityService.class,
  AdminTestBeans.class,
  InternalSecurityConfigTest.TestKeys.class
})
class InternalSecurityConfigTest {

  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final String USER_ISSUER = "https://auth.test/application/o/traveler-admin/";
  private static final ServiceTokens USER = new ServiceTokens();

  @TestConfiguration
  static class TestKeys {
    /** The decoder of the staff tokens: the same rules, another key and issuer. */
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return USER.decoder(USER_ISSUER, "traveler-admin");
    }

    @Bean
    @Primary
    InternalJwtDecoder testInternalJwtDecoder() {
      return SERVICE.decoder();
    }
  }

  @Autowired private MockMvc mvc;

  private static String bearer(String token) {
    return "Bearer " + token;
  }

  private static String serviceToken(String issuer, String audience, Instant expiresAt) {
    return SERVICE.token(issuer, List.of(audience), "service-account", expiresAt);
  }

  private String userToken() {
    return USER.token(
        USER_ISSUER, List.of("traveler-admin"), "staff-subject", Instant.now().plusSeconds(300));
  }

  @Test
  void aServiceTokenOfTheTouristBackendPasses() throws Exception {
    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.service").value("admin-backend"));
  }

  @Test
  void noTokenIs401AsProblemDetail() throws Exception {
    mvc.perform(get("/internal/v1/status"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void aStaffTokenIsRejected() throws Exception {
    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(userToken())))
        .andExpect(status().isUnauthorized());
  }

  private static final String IDENTITY =
      "/internal/v1/identities/6f1c2b1e-0000-4000-8000-000000000001";

  @Test
  void theIdentityDeletionNeedsTheServiceTokenOfTheTouristBackend() throws Exception {
    mvc.perform(delete(IDENTITY)).andExpect(status().isUnauthorized());
    mvc.perform(delete(IDENTITY).header(HttpHeaders.AUTHORIZATION, bearer(userToken())))
        .andExpect(status().isUnauthorized());
    String otherClient =
        serviceToken(
            ServiceTokens.ISSUER, "traveler-admin-backend", Instant.now().plusSeconds(300));
    mvc.perform(delete(IDENTITY).header(HttpHeaders.AUTHORIZATION, bearer(otherClient)))
        .andExpect(status().isUnauthorized());

    mvc.perform(delete(IDENTITY).header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isNoContent());
  }

  @Test
  void aServiceTokenOfAnotherAudienceIsRejected() throws Exception {
    String token =
        serviceToken(
            ServiceTokens.ISSUER, "traveler-admin-backend", Instant.now().plusSeconds(300));

    mvc.perform(get("/internal/v1/status").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aServiceTokenOfAnotherIssuerIsRejected() throws Exception {
    String token =
        serviceToken(
            "https://auth.test/application/o/traveler-admin-backend/",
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
    mvc.perform(
            get("/internal/v1/status")
                .header(HttpHeaders.AUTHORIZATION, bearer(new ServiceTokens().token())))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aServiceTokenIsRejectedOnTheStaffApi() throws Exception {
    mvc.perform(get("/admin/me").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/admin/attractions").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isUnauthorized());
  }
}
