package ro.upb.traveler.tourist.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.tourist.account.AccountPage;
import ro.upb.traveler.tourist.account.AccountService;
import ro.upb.traveler.tourist.account.AccountSummary;
import ro.upb.traveler.tourist.internal.AppUsersInternalController;

/** The app-users operations: mapping, error codes of the contract and the service token. */
@WebMvcTest(controllers = AppUsersInternalController.class)
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  AppUsersInternalControllerTest.TestKeys.class
})
class AppUsersInternalControllerTest {

  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final TestTokens USER = new TestTokens();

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
      return USER.decoder();
    }
  }

  @Autowired private MockMvc mvc;
  @MockitoBean private AccountService accounts;
  @MockitoBean private CurrentUserResolver resolver;

  private final UUID id = UUID.randomUUID();

  private AccountSummary summary(String status) {
    return new AccountSummary(
        id,
        status,
        Instant.parse("2026-11-02T08:15:00Z"),
        null,
        "Ana",
        "Popescu",
        "+40 7** *** 123");
  }

  @Test
  void theListMapsTheMinimalFieldsAndThePage() throws Exception {
    when(accounts.list("ana", 1, 5))
        .thenReturn(new AccountPage(List.of(summary("active")), 1, 5, 6, 2));

    mvc.perform(
            get("/internal/v1/app-users")
                .param("query", "ana")
                .param("page", "1")
                .param("size", "5")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(id.toString()))
        .andExpect(jsonPath("$.items[0].status").value("active"))
        .andExpect(jsonPath("$.items[0].phoneMasked").value("+40 7** *** 123"))
        .andExpect(jsonPath("$.items[0].lastLoginAt").doesNotExist())
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.totalItems").value(6))
        .andExpect(jsonPath("$.totalPages").value(2));
  }

  @Test
  void theListDefaultsToThePageZeroOfTwentyItems() throws Exception {
    when(accounts.list(null, 0, 20)).thenReturn(new AccountPage(List.of(), 0, 20, 0, 0));

    mvc.perform(get("/internal/v1/app-users").header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty());
  }

  @Test
  void aSizeOutsideTheLimitsIsAnInvalidRequestWithItsCode() throws Exception {
    mvc.perform(
            get("/internal/v1/app-users")
                .param("size", "101")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    mvc.perform(
            get("/internal/v1/app-users")
                .param("page", "-1")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    verifyNoInteractions(accounts);
  }

  @Test
  void deactivateAnswersTheAccountAfterTheCall() throws Exception {
    when(accounts.deactivate(id)).thenReturn(Optional.of(summary("deactivated")));

    mvc.perform(
            post("/internal/v1/app-users/" + id + "/deactivate")
                .header("Idempotency-Key", "k1")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("deactivated"));
  }

  @Test
  void reactivateAnswersTheAccountAfterTheCall() throws Exception {
    when(accounts.reactivate(id)).thenReturn(Optional.of(summary("active")));

    mvc.perform(
            post("/internal/v1/app-users/" + id + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"));
  }

  @Test
  void anUnknownAccountIs404WithItsCode() throws Exception {
    when(accounts.deactivate(any())).thenReturn(Optional.empty());
    when(accounts.reactivate(any())).thenReturn(Optional.empty());

    mvc.perform(
            post("/internal/v1/app-users/" + id + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("APP_USER_NOT_FOUND"));
    mvc.perform(
            post("/internal/v1/app-users/" + id + "/reactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("APP_USER_NOT_FOUND"));
  }

  @Test
  void anIdThatIsNotAUuidIsAnInvalidRequest() throws Exception {
    mvc.perform(
            post("/internal/v1/app-users/not-a-uuid/deactivate")
                .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void withoutAServiceTokenNothingIsChanged() throws Exception {
    mvc.perform(post("/internal/v1/app-users/" + id + "/deactivate"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/internal/v1/app-users")).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/internal/v1/app-users/" + id + "/deactivate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER.token("someone")))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(accounts);
  }

  @Test
  void theServiceIsCalledOnceWithTheId() throws Exception {
    when(accounts.deactivate(id)).thenReturn(Optional.of(summary("deactivated")));

    mvc.perform(
        post("/internal/v1/app-users/" + id + "/deactivate")
            .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer()));

    verify(accounts).deactivate(id);
  }
}
