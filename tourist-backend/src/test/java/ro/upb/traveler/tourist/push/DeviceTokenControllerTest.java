package ro.upb.traveler.tourist.push;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** PUT and DELETE /me/device-token without security and database. */
@WebMvcTest(DeviceTokenController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({PushExceptionHandler.class, DeviceTokenControllerTest.FixedUser.class})
class DeviceTokenControllerTest {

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
  @MockitoBean private DeviceTokenRepository tokens;

  private org.springframework.test.web.servlet.ResultActions register(String body)
      throws Exception {
    return mvc.perform(
        put("/me/device-token").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  void registersTheTokenOfTheSignedInUser() throws Exception {
    register("{\"platform\":\"android\",\"token\":\"abc\"}").andExpect(status().isNoContent());

    verify(tokens).upsert(USER.id(), "android", "abc");
  }

  @Test
  void iosIsAccepted() throws Exception {
    register("{\"platform\":\"ios\",\"token\":\"abc\"}").andExpect(status().isNoContent());

    verify(tokens).upsert(USER.id(), "ios", "abc");
  }

  @Test
  void aTokenOf4096CharactersIsAcceptedAndOneMoreIsNot() throws Exception {
    register("{\"platform\":\"android\",\"token\":\"" + "x".repeat(4096) + "\"}")
        .andExpect(status().isNoContent());
    register("{\"platform\":\"android\",\"token\":\"" + "x".repeat(4097) + "\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("token must have at most 4096 characters"));
  }

  @Test
  void anotherPlatformIsRejected() throws Exception {
    register("{\"platform\":\"web\",\"token\":\"abc\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("platform must be android or ios"));
    register("{\"token\":\"abc\"}").andExpect(status().isBadRequest());

    verify(tokens, never()).upsert(any(), any(), any());
  }

  @Test
  void aBlankOrMissingTokenIsRejected() throws Exception {
    register("{\"platform\":\"ios\",\"token\":\"  \"}").andExpect(status().isBadRequest());
    register("{\"platform\":\"ios\"}").andExpect(status().isBadRequest());
  }

  @Test
  void deletesOnlyTheTokenOfTheSignedInUser() throws Exception {
    mvc.perform(delete("/me/device-token").param("token", "abc")).andExpect(status().isNoContent());

    verify(tokens).delete(USER.id(), "abc");
  }

  @Test
  void deleteWithoutATokenIsABadRequest() throws Exception {
    mvc.perform(delete("/me/device-token")).andExpect(status().isBadRequest());
  }
}
