package ro.upb.traveler.tourist.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;
import ro.upb.traveler.tourist.danger.AttractionNotFoundException;
import ro.upb.traveler.tourist.danger.DangerResult;
import ro.upb.traveler.tourist.danger.DangerService;
import ro.upb.traveler.tourist.internal.AttractionsInternalController;

/**
 * POST /internal/v1/attractions/{id}/danger with the security of the application: the service token
 * of the admin backend is needed, errors carry the code of the contract.
 */
@WebMvcTest(controllers = AttractionsInternalController.class)
@Import({SecurityConfig.class, ProblemResponses.class, DangerInternalApiTest.TestKeys.class})
class DangerInternalApiTest {

  private static final ServiceTokens SERVICE = new ServiceTokens();
  private static final TestTokens USER = new TestTokens();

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
  @MockitoBean private DangerService danger;

  private final UUID id = UUID.randomUUID();

  private ResultActions call(String body) throws Exception {
    return mvc.perform(
        post("/internal/v1/attractions/" + id + "/danger")
            .header(HttpHeaders.AUTHORIZATION, SERVICE.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  @Test
  void flaggingReturnsTheTouristsAndThePoints() throws Exception {
    given(danger.apply(id, true, "Drum închis", 150)).willReturn(new DangerResult(12, 120));

    call("{\"dangerFlag\":true,\"dangerMessage\":\"Drum închis\",\"dangerRadiusM\":150}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(12))
        .andExpect(jsonPath("$.pointsAwarded").value(120));
  }

  @Test
  void clearingNeedsNoMessage() throws Exception {
    given(danger.apply(id, false, null, 150)).willReturn(new DangerResult(0, 0));

    call("{\"dangerFlag\":false,\"dangerRadiusM\":150}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.affectedTourists").value(0))
        .andExpect(jsonPath("$.pointsAwarded").value(0));
  }

  @Test
  void aFlagWithoutAMessageIs400WithTheCode() throws Exception {
    call("{\"dangerFlag\":true,\"dangerRadiusM\":150}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        .andExpect(
            jsonPath("$.detail").value("dangerMessage is required when dangerFlag is true."));
    call("{\"dangerFlag\":true,\"dangerMessage\":\"  \",\"dangerRadiusM\":150}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

    verify(danger, never()).apply(any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any());
  }

  @Test
  void aBodyBreakingTheContractIs400WithTheCode() throws Exception {
    call("{\"dangerFlag\":true,\"dangerMessage\":\"x\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    call("{\"dangerFlag\":true,\"dangerMessage\":\"x\",\"dangerRadiusM\":0}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    call("not json")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
  }

  @Test
  void anUnknownAttractionIs404WithTheCode() throws Exception {
    given(danger.apply(id, true, "x", 100)).willThrow(new AttractionNotFoundException());

    call("{\"dangerFlag\":true,\"dangerMessage\":\"x\",\"dangerRadiusM\":100}")
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ATTRACTION_NOT_FOUND"));
  }

  @Test
  void withoutAServiceTokenTheAnswerIs401() throws Exception {
    mvc.perform(
            post("/internal/v1/attractions/" + id + "/danger")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dangerFlag\":false,\"dangerRadiusM\":150}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aTouristTokenIsRejected() throws Exception {
    mvc.perform(
            post("/internal/v1/attractions/" + id + "/danger")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + USER.token("some-user"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"dangerFlag\":false,\"dangerRadiusM\":150}"))
        .andExpect(status().isUnauthorized());

    verify(danger, never()).apply(any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), any());
  }
}
