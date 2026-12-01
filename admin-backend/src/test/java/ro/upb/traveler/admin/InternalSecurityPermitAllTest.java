package ro.upb.traveler.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;

/** The local-development switch: no token needed on /internal/**, and only there. */
@WebMvcTest(
    controllers = InternalApiController.class,
    properties = "traveler.internal-auth.permit-all=true")
@Import({
  SecurityConfig.class,
  InboxService.class,
  TouristIdentityService.class,
  AdminTestBeans.class
})
class InternalSecurityPermitAllTest {

  @Autowired private MockMvc mvc;

  @Test
  void internalEndpointsNeedNoTokenWhenTheSwitchIsOn() throws Exception {
    mvc.perform(get("/internal/v1/status")).andExpect(status().isOk());
  }

  @Test
  void adminEndpointsStillNeedAToken() throws Exception {
    mvc.perform(get("/admin/me")).andExpect(status().isUnauthorized());
  }
}
