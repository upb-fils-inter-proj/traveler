package ro.upb.traveler.tourist.routes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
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

/** The route endpoints answer 503 FEATURE_UNAVAILABLE while the routes feature is off. */
@WebMvcTest(RouteController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
  FeaturesWebConfig.class,
  RouteExceptionHandler.class,
  FeatureGatedRoutesTest.TestBeans.class
})
class FeatureGatedRoutesTest {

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

  private static final String BODY = "{\"lat\":45.36,\"lon\":25.54,\"durationMinutes\":60}";

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @MockitoBean private RouteService routes;

  @BeforeEach
  void everythingOn() {
    table.clear();
  }

  private void routesOff() {
    table.with("routes", false, "unavailable: something");
  }

  @Test
  void generatingARouteAnswers503WithRoutesOffAndIsNotProcessed() throws Exception {
    routesOff();

    mvc.perform(asUser(post("/routes")).content(BODY))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Retry-After", "10"))
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("routes"));

    verifyNoInteractions(routes);
  }

  @Test
  void readingTheCurrentRouteAnswers503WithRoutesOff() throws Exception {
    routesOff();

    mvc.perform(asUser(get("/routes/current")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("routes"));

    verifyNoInteractions(routes);
  }

  @Test
  void dismissingTheRouteAnswers503WithRoutesOff() throws Exception {
    routesOff();

    mvc.perform(asUser(delete("/routes/current")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("routes"));

    verifyNoInteractions(routes);
  }

  @Test
  void withRoutesOnTheEndpointsWork() throws Exception {
    given(routes.current(USER.id())).willReturn(Optional.empty());
    given(routes.generate(any(), any(), anyInt(), anyString())).willReturn(RouteDto.empty(60));

    mvc.perform(asUser(get("/routes/current"))).andExpect(status().isNoContent());
    mvc.perform(asUser(delete("/routes/current"))).andExpect(status().isNoContent());
    mvc.perform(asUser(post("/routes")).content(BODY)).andExpect(status().isOk());

    verify(routes).dismiss(USER.id());
  }

  @Test
  void otherFeaturesOffDoNotAffectRoutes() throws Exception {
    table.with("alerts", false, "unavailable: something");
    table.with("checkin", false, "unavailable: something");
    given(routes.current(USER.id())).willReturn(Optional.empty());

    mvc.perform(asUser(get("/routes/current"))).andExpect(status().isNoContent());
  }
}
