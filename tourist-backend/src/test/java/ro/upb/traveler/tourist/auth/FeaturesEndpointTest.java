package ro.upb.traveler.tourist.auth;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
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
import ro.upb.traveler.tourist.features.FeatureFlagService;
import ro.upb.traveler.tourist.features.FeaturesController;
import ro.upb.traveler.tourist.features.InMemoryFeatureFlags;

/** GET /features behind the real security chain, with the flags in memory. */
@WebMvcTest(controllers = FeaturesController.class)
@Import({
  SecurityConfig.class,
  ProblemResponses.class,
  WebConfig.class,
  CurrentUserArgumentResolver.class,
  FeaturesEndpointTest.TestBeans.class
})
class FeaturesEndpointTest {

  private static final TestTokens TOKENS = new TestTokens();
  private static final UUID USER = UUID.randomUUID();

  @TestConfiguration
  static class TestBeans {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }

    @Bean
    InMemoryFeatureFlags table() {
      return new InMemoryFeatureFlags();
    }

    @Bean
    FeatureFlagService flags(InMemoryFeatureFlags table) {
      return new FeatureFlagService(table, Clock.systemUTC(), Duration.ZERO);
    }
  }

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @MockitoBean private CurrentUserResolver resolver;

  @org.junit.jupiter.api.BeforeEach
  void everythingOn() {
    table.clear();
  }

  private void signedIn(AccountStatus status) {
    given(resolver.resolve(TestTokens.ISSUER, "sub-1"))
        .willReturn(Optional.of(new CurrentUser(USER, status)));
  }

  private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder features() {
    return get("/features").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token("sub-1"));
  }

  @Test
  void aSignedInTouristSeesEverySwitchOn() throws Exception {
    signedIn(AccountStatus.ACTIVE);

    mvc.perform(features())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.flags.length()").value(6))
        .andExpect(jsonPath("$.flags[0].key").value("checkin"))
        .andExpect(jsonPath("$.flags[1].key").value("routes"))
        .andExpect(jsonPath("$.flags[2].key").value("marketplace"))
        .andExpect(jsonPath("$.flags[3].key").value("vouchers"))
        .andExpect(jsonPath("$.flags[4].key").value("profile"))
        .andExpect(jsonPath("$.flags[5].key").value("alerts"))
        .andExpect(jsonPath("$.flags[?(@.enabled == false)]").isEmpty())
        .andExpect(jsonPath("$.flags[0].reason").value((Object) null))
        .andExpect(jsonPath("$.updatedAt").isString());
  }

  @Test
  void anAccountThatIsStillCompletingItsProfileMayAskToo() throws Exception {
    signedIn(AccountStatus.PROFILE_PENDING);

    mvc.perform(features()).andExpect(status().isOk());
  }

  @Test
  void aFeatureThatIsOffShowsWhyInAStableWord() throws Exception {
    signedIn(AccountStatus.ACTIVE);
    table.with("profile", false, "unavailable: sms provider");
    table.with("alerts", false, "manual: planned maintenance, back at noon");

    mvc.perform(features())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.flags[?(@.key == 'profile')].enabled").value(false))
        .andExpect(jsonPath("$.flags[?(@.key == 'profile')].reason").value("unavailable"))
        .andExpect(jsonPath("$.flags[?(@.key == 'alerts')].reason").value("maintenance"))
        .andExpect(jsonPath("$.flags[?(@.key == 'checkin')].enabled").value(true));
  }

  @Test
  void withoutATokenTheAnswerIs401() throws Exception {
    mvc.perform(get("/features")).andExpect(status().isUnauthorized());
  }

  @Test
  void aDeactivatedAccountGets403() throws Exception {
    signedIn(AccountStatus.DEACTIVATED);

    mvc.perform(features()).andExpect(status().isForbidden());
  }
}
