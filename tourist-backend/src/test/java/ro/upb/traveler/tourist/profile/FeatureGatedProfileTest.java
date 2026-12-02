package ro.upb.traveler.tourist.profile;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import ro.upb.traveler.tourist.sms.SmsUnavailableException;

/**
 * Sending a code and saving the profile answer 503 FEATURE_UNAVAILABLE while the profile feature is
 * off. Reading the profile does not need the SMS provider and keeps working.
 */
@WebMvcTest(ProfileController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({FeaturesWebConfig.class, FeatureGatedProfileTest.TestBeans.class})
class FeatureGatedProfileTest {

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

  private static final String SEND = "{\"phone\": \"+40721234567\"}";
  private static final String PROFILE =
      """
      {"firstName": "Ana", "lastName": "Pop", "phone": "+40721234567", "code": "123456",
       "ageConfirmed": true, "language": "en"}
      """;

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryFeatureFlags table;
  @MockitoBean private ProfileService profiles;
  @MockitoBean private PhoneVerificationService verification;

  @BeforeEach
  void everythingOn() {
    table.clear();
  }

  private void profileOff() {
    table.with("profile", false, "unavailable: sms provider");
  }

  @Test
  void sendingACodeAnswers503WithProfileOffAndSendsNothing() throws Exception {
    profileOff();

    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Retry-After", "10"))
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("profile"));

    verifyNoInteractions(verification);
  }

  @Test
  void savingTheProfileAnswers503WithProfileOffAndSavesNothing() throws Exception {
    profileOff();

    mvc.perform(asUser(put("/me/profile")).content(PROFILE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("profile"));

    verifyNoInteractions(profiles);
  }

  @Test
  void readingTheProfileKeepsWorkingWithProfileOff() throws Exception {
    profileOff();
    given(profiles.find(USER.id())).willReturn(Optional.empty());

    // 404 is the answer of the handler: the request reached it.
    mvc.perform(asUser(get("/me/profile")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PROFILE_NOT_FOUND"));
  }

  @Test
  void withProfileOnSendingAndSavingWork() throws Exception {
    given(profiles.save(any(), any()))
        .willReturn(
            new ProfileDto(USER.id(), "Ana", "Pop", "+40721234567", "en", 0, AccountStatus.ACTIVE));

    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND)).andExpect(status().isAccepted());
    mvc.perform(asUser(put("/me/profile")).content(PROFILE)).andExpect(status().isOk());

    verify(verification).sendCode(USER.id(), "+40721234567");
  }

  @Test
  void otherFeaturesOffDoNotAffectTheProfile() throws Exception {
    table.with("routes", false, "unavailable: something");
    table.with("alerts", false, "unavailable: something");

    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND)).andExpect(status().isAccepted());
  }

  @Test
  void aFailingProviderAnswersLikeAFeatureThatIsOffBeforeTheFlagChanges() throws Exception {
    doThrow(new SmsUnavailableException("breaker open", null))
        .when(verification)
        .sendCode(any(), any());
    given(profiles.save(any(), any())).willThrow(new SmsUnavailableException("timeout", null));

    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("profile"));
    mvc.perform(asUser(put("/me/profile")).content(PROFILE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("FEATURE_UNAVAILABLE"))
        .andExpect(jsonPath("$.feature").value("profile"));
  }

  @Test
  void aNumberOrLimitRefusedByTheProviderIsA400Or429NotA503() throws Exception {
    doThrow(new ro.upb.traveler.tourist.sms.SmsRejectedException.InvalidPhone("To"))
        .when(verification)
        .sendCode(any(), any());
    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].code").value("PHONE_INVALID"));

    doThrow(new ro.upb.traveler.tourist.sms.SmsRejectedException.NotReachable("21608"))
        .when(verification)
        .sendCode(any(), any());
    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].code").value("PHONE_NOT_REACHABLE"));

    doThrow(new ro.upb.traveler.tourist.sms.SmsRejectedException.TooManyRequests("60203"))
        .when(verification)
        .sendCode(any(), any());
    mvc.perform(asUser(post("/me/phone/send-code")).content(SEND))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                .string("Retry-After", "600"));
  }
}
