package ro.upb.traveler.tourist.danger;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.FeatureFlagService;
import ro.upb.traveler.tourist.features.FeaturesWebConfig;
import ro.upb.traveler.tourist.features.InMemoryFeatureFlags;

/**
 * The alerts endpoint follows the alerts feature, not routes, although its path is under
 * /routes/current.
 */
@WebMvcTest(AlertController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
  FeaturesWebConfig.class,
  AlertExceptionHandler.class,
  FeatureGatedAlertsTest.TestBeans.class
})
class FeatureGatedAlertsTest {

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

  private static final String CURRENT_USER =
      "ro.upb.traveler.tourist.auth.AccountStatusFilter.CURRENT_USER";
  private static final CurrentUser USER = new CurrentUser(UUID.randomUUID(), AccountStatus.ACTIVE);

  private static MockHttpServletRequestBuilder asUser(MockHttpServletRequestBuilder request) {
    return request.requestAttr(CURRENT_USER, USER).contentType(MediaType.APPLICATION_JSON);
  }

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @MockitoBean private AlertService alerts;

  @BeforeEach
  void everythingOn() {
    table.clear();
  }

  @Test
  void withAlertsOffTheEndpointAnswers503AndIsNotProcessed() throws Exception {
    table.with("alerts", false, "unavailable: something");

    mvc.perform(asUser(get("/routes/current/alerts")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("alerts"));

    verifyNoInteractions(alerts);
  }

  @Test
  void withAlertsOnTheEndpointWorks() throws Exception {
    given(alerts.alerts(USER.id(), null))
        .willReturn(Optional.of(new AlertsDto(List.of(), Instant.parse("2026-12-20T10:00:00Z"))));

    mvc.perform(asUser(get("/routes/current/alerts")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts").isEmpty());
  }

  @Test
  void routesOffDoesNotSwitchAlertsOff() throws Exception {
    table.with("routes", false, "unavailable: something");
    given(alerts.alerts(USER.id(), null)).willReturn(Optional.empty());

    mvc.perform(asUser(get("/routes/current/alerts"))).andExpect(status().isNoContent());
  }

  @Test
  void checkinAndMarketplaceOffDoNotAffectAlerts() throws Exception {
    table.with("checkin", false, "unavailable: something");
    table.with("marketplace", false, "unavailable: something");
    given(alerts.alerts(USER.id(), null)).willReturn(Optional.empty());

    mvc.perform(asUser(get("/routes/current/alerts"))).andExpect(status().isNoContent());
  }
}
