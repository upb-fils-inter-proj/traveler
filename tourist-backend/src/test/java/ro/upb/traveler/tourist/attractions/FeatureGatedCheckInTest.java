package ro.upb.traveler.tourist.attractions;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.FeatureFlagService;
import ro.upb.traveler.tourist.features.FeaturesWebConfig;
import ro.upb.traveler.tourist.features.InMemoryFeatureFlags;

/** POST /claims answers 503 FEATURE_UNAVAILABLE while the check-in feature is off. */
@WebMvcTest(controllers = ClaimController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({FeaturesWebConfig.class, FeatureGatedCheckInTest.TestBeans.class})
class FeatureGatedCheckInTest {

  @TestConfiguration
  static class TestBeans {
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
  @MockitoBean private ClaimService claims;

  @org.junit.jupiter.api.BeforeEach
  void everythingOn() {
    table.clear();
  }

  @Test
  void withCheckinOffTheClaimAnswers503AndIsNotProcessed() throws Exception {
    table.with("checkin", false, "unavailable: something");

    mvc.perform(
            MockMvcRequestBuilders.post("/claims")
                .requestAttr(
                    "ro.upb.traveler.tourist.auth.AccountStatusFilter.CURRENT_USER",
                    new CurrentUser(UUID.randomUUID(), AccountStatus.ACTIVE))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("checkin"));

    verifyNoInteractions(claims);
  }
}
