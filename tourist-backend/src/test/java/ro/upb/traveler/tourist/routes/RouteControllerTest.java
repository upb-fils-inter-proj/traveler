package ro.upb.traveler.tourist.routes;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import ro.upb.traveler.tourist.attractions.CatalogUnavailableException;
import ro.upb.traveler.tourist.attractions.Coordinates;
import ro.upb.traveler.tourist.attractions.InvalidRequestException;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.routes.RouteDto.LocationDto;
import ro.upb.traveler.tourist.routes.RouteDto.StopDto;

/** The route endpoints without security and database: status codes, body shape and errors. */
@WebMvcTest(RouteController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({RouteExceptionHandler.class, RouteControllerTest.FixedUser.class})
class RouteControllerTest {

  private static final CurrentUser USER = new CurrentUser(UUID.randomUUID(), AccountStatus.ACTIVE);

  /** Stands in for the account filter: every request comes from USER. */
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
  @MockitoBean private RouteService routes;

  private final UUID attraction = UUID.randomUUID();

  private RouteDto route() {
    return new RouteDto(
        UUID.randomUUID(),
        60,
        42,
        OffsetDateTime.parse("2026-12-15T00:00:00+02:00"),
        1,
        List.of(new StopDto(attraction, 1, 25, new LocationDto(45.36, 25.54), "Peleș", false)),
        null);
  }

  private static final String BODY = "{\"lat\":45.36,\"lon\":25.54,\"durationMinutes\":60}";

  @Test
  void generatingARouteAnswers201WithTheStops() throws Exception {
    given(routes.generate(eq(USER.id()), any(Coordinates.class), eq(60), eq("ro")))
        .willReturn(route());

    mvc.perform(post("/routes").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.durationMinutes").value(60))
        .andExpect(jsonPath("$.totalMinutes").value(42))
        .andExpect(jsonPath("$.stopsLeft").value(1))
        .andExpect(jsonPath("$.stops[0].attractionId").value(attraction.toString()))
        .andExpect(jsonPath("$.stops[0].order").value(1))
        .andExpect(jsonPath("$.stops[0].pinnedPoints").value(25))
        .andExpect(jsonPath("$.stops[0].location.lat").value(45.36))
        .andExpect(jsonPath("$.stops[0].name").value("Peleș"))
        .andExpect(jsonPath("$.stops[0].claimed").value(false))
        .andExpect(jsonPath("$.expiresAt").exists());
  }

  @Test
  void theLanguageParameterIsPassedOn() throws Exception {
    given(routes.generate(any(), any(), anyInt(), eq("en"))).willReturn(route());
    mvc.perform(post("/routes?lang=en").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isCreated());
  }

  @Test
  void nothingInReachAnswers200WithAReasonAndNoStops() throws Exception {
    given(routes.generate(any(), any(), anyInt(), anyString())).willReturn(RouteDto.empty(30));

    mvc.perform(
            post("/routes")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lat\":45.36,\"lon\":25.54,\"durationMinutes\":30}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stops").isEmpty())
        .andExpect(jsonPath("$.reason").value("NO_ATTRACTIONS_IN_REACH"))
        .andExpect(jsonPath("$.id").doesNotExist());
  }

  @Test
  void aBadDurationOrPositionIs400() throws Exception {
    for (String body :
        List.of(
            "{\"lat\":45.36,\"lon\":25.54,\"durationMinutes\":45}",
            "{\"lat\":45.36,\"lon\":25.54}",
            "{\"lat\":95,\"lon\":25.54,\"durationMinutes\":60}",
            "{\"lon\":25.54,\"durationMinutes\":60}")) {
      mvc.perform(post("/routes").contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").exists());
    }
  }

  @Test
  void aBadLanguageIs400() throws Exception {
    given(routes.generate(any(), any(), anyInt(), eq("fr")))
        .willThrow(new InvalidRequestException("lang must be ro or en"));
    mvc.perform(post("/routes?lang=fr").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isBadRequest());
  }

  @Test
  void withoutACatalogueTheAnswerIs503() throws Exception {
    given(routes.generate(any(), any(), anyInt(), anyString()))
        .willThrow(new CatalogUnavailableException(null));
    mvc.perform(post("/routes").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void theCurrentRouteIsReturnedOr204() throws Exception {
    given(routes.current(USER.id())).willReturn(Optional.of(route()));
    mvc.perform(get("/routes/current"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.stops.length()").value(1));

    given(routes.current(USER.id())).willReturn(Optional.empty());
    mvc.perform(get("/routes/current")).andExpect(status().isNoContent());
  }

  @Test
  void dismissingAnswers204() throws Exception {
    mvc.perform(delete("/routes/current")).andExpect(status().isNoContent());
    verify(routes).dismiss(USER.id());
  }
}
