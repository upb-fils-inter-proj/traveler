package ro.upb.traveler.tourist.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.tourist.internal.StatusInternalController;

/** The local-development switch: no token needed on /internal/**, and only there. */
@WebMvcTest(
    controllers = StatusInternalController.class,
    properties = "traveler.internal-auth.permit-all=true")
@Import({SecurityConfig.class, ProblemResponses.class})
class InternalSecurityPermitAllTest {

  @Autowired private MockMvc mvc;
  @MockitoBean private CurrentUserResolver resolver;

  @Test
  void internalEndpointsNeedNoTokenWhenTheSwitchIsOn() throws Exception {
    mvc.perform(get("/internal/v1/status")).andExpect(status().isOk());
  }

  @Test
  void otherEndpointsStillNeedAToken() throws Exception {
    mvc.perform(get("/me/profile")).andExpect(status().isUnauthorized());
  }
}
