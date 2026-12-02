package ro.upb.traveler.tourist.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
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

/** Token validation and the account check, with real signed tokens and no database. */
@WebMvcTest(controllers = {AuthController.class, SecurityConfigTest.ProbeController.class})
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  WebConfig.class,
  CurrentUserArgumentResolver.class,
  SecurityConfigTest.TestKeys.class,
  SecurityConfigTest.ProbeController.class
})
class SecurityConfigTest {

  private static final TestTokens TOKENS = new TestTokens();
  private static final UUID USER = UUID.randomUUID();

  @RestController
  static class ProbeController {
    @GetMapping("/probe")
    String probe(CurrentUser user) {
      return user.id().toString();
    }
  }

  @TestConfiguration
  static class TestKeys {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  @Autowired private MockMvc mvc;
  @MockitoBean private CurrentUserResolver resolver;
  @MockitoBean private AuthService auth;

  private static String bearer(String token) {
    return "Bearer " + token;
  }

  @Test
  void aValidTokenOfAnActiveAccountIsAccepted() throws Exception {
    given(resolver.resolve(TestTokens.ISSUER, "sub-1"))
        .willReturn(Optional.of(new CurrentUser(USER, AccountStatus.ACTIVE)));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("sub-1"))))
        .andExpect(status().isOk())
        .andExpect(content().string(USER.toString()));
  }

  @Test
  void aRequestWithoutTokenIsAnsweredWith401AsProblemDetail() throws Exception {
    mvc.perform(get("/probe"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(401));
  }

  @Test
  void aTokenOfTheAdminAudienceIsRejected() throws Exception {
    String token =
        TOKENS.token(
            TestTokens.ISSUER, List.of("traveler-admin"), "sub-1", Instant.now().plusSeconds(300));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenOfAnotherIssuerIsRejected() throws Exception {
    String token =
        TOKENS.token(
            "https://auth.test/application/o/other/",
            List.of(TestTokens.AUDIENCE),
            "sub-1",
            Instant.now().plusSeconds(300));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anExpiredTokenIsRejected() throws Exception {
    String token =
        TOKENS.token(
            TestTokens.ISSUER,
            List.of(TestTokens.AUDIENCE),
            "sub-1",
            Instant.now().minusSeconds(3600));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenSignedWithAnotherKeyIsRejected() throws Exception {
    String token = new TestTokens().token("sub-1");

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(token)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anAccountWithoutSessionGets403() throws Exception {
    given(resolver.resolve(eq(TestTokens.ISSUER), any())).willReturn(Optional.empty());

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("new"))))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(
            jsonPath("$.detail")
                .value("No session for this account. Call POST /auth/session first."))
        .andExpect(jsonPath("$.code").value("ACCOUNT_UNKNOWN"));
  }

  @Test
  void aDeactivatedAccountGets403() throws Exception {
    given(resolver.resolve(TestTokens.ISSUER, "sub-2"))
        .willReturn(Optional.of(new CurrentUser(USER, AccountStatus.DEACTIVATED)));

    mvc.perform(get("/probe").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("sub-2"))))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.detail").value("This account is deactivated."))
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"));
  }

  @Test
  void sessionAndLogoutDoNotNeedAnExistingAccount() throws Exception {
    given(auth.startSession(any()))
        .willReturn(new SessionDto(USER, AccountStatus.PROFILE_PENDING, false));

    mvc.perform(
            post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("new"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(USER.toString()))
        .andExpect(jsonPath("$.status").value("profile_pending"))
        .andExpect(jsonPath("$.profileComplete").value(false));
    mvc.perform(post("/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("new"))))
        .andExpect(status().isNoContent());
  }

  @Test
  void aDeactivatedAccountGets403ProblemDetailFromSession() throws Exception {
    given(auth.startSession(any())).willThrow(new AccountDeactivatedException());

    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(TOKENS.token("d"))))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("ACCOUNT_DEACTIVATED"));
  }

  @Test
  void sessionWithoutTokenIs401() throws Exception {
    mvc.perform(post("/auth/session")).andExpect(status().isUnauthorized());
  }
}
