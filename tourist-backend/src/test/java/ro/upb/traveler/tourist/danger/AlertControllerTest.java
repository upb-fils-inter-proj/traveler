package ro.upb.traveler.tourist.danger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.danger.AlertsDto.AlertDto;
import ro.upb.traveler.tourist.danger.AlertsDto.Location;

/** GET /routes/current/alerts: status codes, the body of the contract and the parameter. */
@WebMvcTest(AlertController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({AlertExceptionHandler.class, AlertControllerTest.FixedUser.class})
class AlertControllerTest {

  private static final CurrentUser USER = new CurrentUser(UUID.randomUUID(), AccountStatus.ACTIVE);

  @TestConfiguration
  static class FixedUser implements WebMvcConfigurer {
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
      resolvers.add(
          new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter p) {
              return CurrentUser.class.equals(p.getParameterType());
            }

            @Override
            public Object resolveArgument(
                MethodParameter p,
                ModelAndViewContainer m,
                NativeWebRequest r,
                WebDataBinderFactory f) {
              return USER;
            }
          });
    }
  }

  @Autowired private MockMvc mvc;
  @MockitoBean private AlertService alerts;

  private final UUID attraction = UUID.randomUUID();

  @Test
  void answersWithTheAlertsAndTheServerTime() throws Exception {
    Instant since = Instant.parse("2026-12-15T09:59:45Z");
    Instant flaggedAt = Instant.parse("2026-12-15T10:00:00Z");
    given(alerts.alerts(USER.id(), since))
        .willReturn(
            Optional.of(
                new AlertsDto(
                    List.of(
                        new AlertDto(
                            attraction,
                            "Peleș",
                            "Drum închis",
                            150,
                            new Location(45.36, 25.54),
                            flaggedAt,
                            25)),
                    Instant.parse("2026-12-15T10:00:10Z"))));

    mvc.perform(get("/routes/current/alerts").param("since", "2026-12-15T09:59:45Z"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts[0].attractionId").value(attraction.toString()))
        .andExpect(jsonPath("$.alerts[0].name").value("Peleș"))
        .andExpect(jsonPath("$.alerts[0].dangerMessage").value("Drum închis"))
        .andExpect(jsonPath("$.alerts[0].dangerRadiusM").value(150))
        .andExpect(jsonPath("$.alerts[0].location.lat").value(45.36))
        .andExpect(jsonPath("$.alerts[0].location.lon").value(25.54))
        .andExpect(jsonPath("$.alerts[0].flaggedAt").value("2026-12-15T10:00:00Z"))
        .andExpect(jsonPath("$.alerts[0].pointsAwarded").value(25))
        .andExpect(jsonPath("$.serverTime").value("2026-12-15T10:00:10Z"));
  }

  @Test
  void withoutAnActiveRouteTheAnswerIs204() throws Exception {
    given(alerts.alerts(eq(USER.id()), any())).willReturn(Optional.empty());

    mvc.perform(get("/routes/current/alerts"))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
  }

  @Test
  void sinceIsOptional() throws Exception {
    given(alerts.alerts(USER.id(), null))
        .willReturn(Optional.of(new AlertsDto(List.of(), Instant.parse("2026-12-15T10:00:00Z"))));

    mvc.perform(get("/routes/current/alerts"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.alerts").isEmpty());

    verify(alerts).alerts(USER.id(), null);
  }

  @Test
  void aSinceThatIsNotAnInstantIsABadRequest() throws Exception {
    mvc.perform(get("/routes/current/alerts").param("since", "yesterday"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("since must be an ISO-8601 instant"));
  }
}
