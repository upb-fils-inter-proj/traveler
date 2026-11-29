package ro.upb.traveler.tourist.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import ro.upb.traveler.tourist.location.InvalidLocationException;
import ro.upb.traveler.tourist.location.LocationController;
import ro.upb.traveler.tourist.location.LocationDto;
import ro.upb.traveler.tourist.location.LocationService;
import ro.upb.traveler.tourist.location.TooManyLocationsException;

/** POST /me/location: status codes and error bodies, with real signed tokens and no database. */
@WebMvcTest(controllers = LocationController.class)
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  WebConfig.class,
  CurrentUserArgumentResolver.class,
  LocationEndpointTest.TestKeys.class
})
class LocationEndpointTest {

  private static final TestTokens TOKENS = new TestTokens();
  private static final UUID USER = UUID.randomUUID();
  private static final String VALID =
      "{\"lat\":44.43,\"lon\":26.1,\"accuracyM\":12,\"recordedAt\":\"2026-06-01T10:00:00Z\"}";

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
  @MockitoBean private LocationService locations;

  private String bearer() {
    given(resolver.resolve(eq(TestTokens.ISSUER), eq("sub-1")))
        .willReturn(Optional.of(new CurrentUser(USER, AccountStatus.ACTIVE)));
    return "Bearer " + TOKENS.token("sub-1");
  }

  private org.springframework.test.web.servlet.ResultActions send(String body) throws Exception {
    return mvc.perform(
        post("/me/location")
            .header(HttpHeaders.AUTHORIZATION, bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  @Test
  void aValidFixIsAnsweredWith204() throws Exception {
    send(VALID).andExpect(status().isNoContent());

    verify(locations).reportLocation(eq(USER), any(LocationDto.class));
  }

  @Test
  void recordedAtIsOptional() throws Exception {
    send("{\"lat\":44.43,\"lon\":26.1,\"accuracyM\":12}").andExpect(status().isNoContent());
  }

  @Test
  void withoutATokenTheAnswerIs401() throws Exception {
    mvc.perform(post("/me/location").contentType(MediaType.APPLICATION_JSON).content(VALID))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aDeactivatedAccountGets403() throws Exception {
    given(resolver.resolve(eq(TestTokens.ISSUER), eq("sub-2")))
        .willReturn(Optional.of(new CurrentUser(USER, AccountStatus.DEACTIVATED)));

    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token("sub-2"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID))
        .andExpect(status().isForbidden());
  }

  @Test
  void anAccountWithoutSessionGets403() throws Exception {
    given(resolver.resolve(eq(TestTokens.ISSUER), eq("sub-3"))).willReturn(Optional.empty());

    mvc.perform(
            post("/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token("sub-3"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID))
        .andExpect(status().isForbidden());
  }

  @Test
  void aLatitudeOutOfRangeGets400AsProblemDetail() throws Exception {
    send("{\"lat\":91,\"lon\":26.1,\"accuracyM\":12}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("lat")));
  }

  @Test
  void aLongitudeOutOfRangeGets400() throws Exception {
    send("{\"lat\":44,\"lon\":-181,\"accuracyM\":12}").andExpect(status().isBadRequest());
  }

  @Test
  void anAccuracyOfZeroOrAboveTenThousandGets400() throws Exception {
    send("{\"lat\":44,\"lon\":26,\"accuracyM\":0}").andExpect(status().isBadRequest());
    send("{\"lat\":44,\"lon\":26,\"accuracyM\":10001}").andExpect(status().isBadRequest());
  }

  @Test
  void aMissingFieldGets400() throws Exception {
    send("{\"lat\":44,\"lon\":26}").andExpect(status().isBadRequest());
  }

  @Test
  void aBodyThatIsNotJsonOrHasABadDateGets400() throws Exception {
    send("not json").andExpect(status().isBadRequest());
    send("{\"lat\":44,\"lon\":26,\"accuracyM\":5,\"recordedAt\":\"yesterday\"}")
        .andExpect(status().isBadRequest());
  }

  @Test
  void aFixWithAnImpossibleTimeGets400() throws Exception {
    willThrow(new InvalidLocationException("recordedAt is more than 10 minutes old."))
        .given(locations)
        .reportLocation(any(), any());

    send(VALID)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("recordedAt is more than 10 minutes old."));
  }

  @Test
  void aBurstGets429WithRetryAfter() throws Exception {
    willThrow(new TooManyLocationsException()).given(locations).reportLocation(any(), any());

    send(VALID)
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "1"));
  }
}
