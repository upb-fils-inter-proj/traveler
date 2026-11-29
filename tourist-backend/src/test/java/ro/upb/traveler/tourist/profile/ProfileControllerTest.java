package ro.upb.traveler.tourist.profile;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.auth.TestAuth;
import ro.upb.traveler.tourist.sms.VerificationResult;

/** The three endpoints with the real security setup and real signed tokens. */
@WebMvcTest(ProfileController.class)
@Import(TestAuth.class)
class ProfileControllerTest {

  private static final UUID USER = UUID.randomUUID();

  @Autowired private MockMvc mvc;
  @Autowired private TestAuth.Accounts accounts;
  @MockitoBean private ProfileService profiles;
  @MockitoBean private PhoneVerificationService verification;

  @BeforeEach
  void signIn() {
    accounts.register("sub", USER, AccountStatus.PROFILE_PENDING);
  }

  private static MockHttpServletRequestBuilder authed(
      MockHttpServletRequestBuilder request, String body) {
    return request
        .header(HttpHeaders.AUTHORIZATION, TestAuth.bearer("sub"))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }

  private static String profileJson(String overrides) {
    String base =
        """
        {"firstName": "Ana", "lastName": "Pop", "phone": "+40721234567", "code": "123456",
         "ageConfirmed": true, "language": "en"
        """;
    return base + overrides + "}";
  }

  private static ProfileDto dto(AccountStatus status) {
    return new ProfileDto(USER, "Ana", "Pop", "+40721234567", "en", 0, status);
  }

  // send-code

  @Test
  void sendCodeAnswers202WithoutBodyAndPassesTheUserAndPhone() throws Exception {
    mvc.perform(authed(post("/me/phone/send-code"), "{\"phone\": \"0721 234 567\"}"))
        .andExpect(status().isAccepted())
        .andExpect(content().string(""));

    verify(verification).sendCode(USER, "0721 234 567");
  }

  @Test
  void sendCodeWithoutPhoneIs400() throws Exception {
    mvc.perform(authed(post("/me/phone/send-code"), "{}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("phone"))
        .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    verifyNoInteractions(verification);
  }

  @Test
  void sendCodeWithAnInvalidPhoneIs400() throws Exception {
    doThrow(ApiException.invalidPhone()).when(verification).sendCode(any(), any());

    mvc.perform(authed(post("/me/phone/send-code"), "{\"phone\": \"123\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("phone"))
        .andExpect(jsonPath("$.errors[0].code").value("PHONE_INVALID"));
  }

  @Test
  void sendCodeForAPhoneOfAnotherAccountIs409() throws Exception {
    doThrow(ApiException.phoneTaken()).when(verification).sendCode(any(), any());

    mvc.perform(authed(post("/me/phone/send-code"), "{\"phone\": \"+40721234567\"}"))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("PHONE_ALREADY_USED"));
  }

  @Test
  void sendCodeAboveTheLimitIs429WithRetryAfter() throws Exception {
    doThrow(ApiException.rateLimited(1800)).when(verification).sendCode(any(), any());

    mvc.perform(authed(post("/me/phone/send-code"), "{\"phone\": \"+40721234567\"}"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1800"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
  }

  @Test
  void sendCodeWithMalformedJsonIs400() throws Exception {
    mvc.perform(authed(post("/me/phone/send-code"), "{nope"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
  }

  @Test
  void sendCodeWithoutTokenIs401() throws Exception {
    mvc.perform(
            post("/me/phone/send-code")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\": \"+40721234567\"}"))
        .andExpect(status().isUnauthorized());
  }

  // PUT /me/profile

  @Test
  void putProfileSavesAndReturnsTheProfile() throws Exception {
    given(profiles.save(eq(new CurrentUser(USER, AccountStatus.PROFILE_PENDING)), any()))
        .willReturn(dto(AccountStatus.ACTIVE));

    mvc.perform(authed(put("/me/profile"), profileJson("")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(USER.toString()))
        .andExpect(jsonPath("$.firstName").value("Ana"))
        .andExpect(jsonPath("$.lastName").value("Pop"))
        .andExpect(jsonPath("$.phone").value("+40721234567"))
        .andExpect(jsonPath("$.language").value("en"))
        .andExpect(jsonPath("$.pointsBalance").value(0))
        .andExpect(jsonPath("$.status").value("active"));
  }

  @Test
  void namesAreTrimmedBeforeTheyReachTheService() throws Exception {
    given(profiles.save(any(), any())).willReturn(dto(AccountStatus.ACTIVE));

    mvc.perform(
            authed(
                put("/me/profile"),
                """
                {"firstName": "  Ana ", "lastName": " Pop", "phone": "+40721234567",
                 "code": "123456", "ageConfirmed": true}
                """))
        .andExpect(status().isOk());

    ArgumentCaptor<ProfileRequest> request = ArgumentCaptor.forClass(ProfileRequest.class);
    verify(profiles).save(any(), request.capture());
    org.assertj.core.api.Assertions.assertThat(request.getValue().firstName()).isEqualTo("Ana");
    org.assertj.core.api.Assertions.assertThat(request.getValue().lastName()).isEqualTo("Pop");
    org.assertj.core.api.Assertions.assertThat(request.getValue().language()).isNull();
  }

  @Test
  void withoutAgeConfirmationTheAnswerIs400WithTheAgeCode() throws Exception {
    mvc.perform(
            authed(
                put("/me/profile"),
                profileJson("").replace("\"ageConfirmed\": true", "\"ageConfirmed\": false")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("ageConfirmed"))
        .andExpect(jsonPath("$.errors[0].code").value("AGE_NOT_CONFIRMED"));
    verifyNoInteractions(profiles);
  }

  @Test
  void aMissingAgeConfirmationIsTheSameAsFalse() throws Exception {
    mvc.perform(
            authed(
                put("/me/profile"),
                """
                {"firstName": "Ana", "lastName": "Pop", "phone": "+40721234567", "code": "123456"}
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].code").value("AGE_NOT_CONFIRMED"));
  }

  @Test
  void invalidFieldsAreListedWithTheirCodes() throws Exception {
    String longName = "x".repeat(81);
    mvc.perform(
            authed(
                put("/me/profile"),
                "{\"firstName\": \"   \", \"lastName\": \""
                    + longName
                    + "\", \"phone\": \"\","
                    + " \"code\": \"\", \"ageConfirmed\": true, \"language\": \"fr\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[?(@.field=='firstName')].code").value("REQUIRED"))
        .andExpect(jsonPath("$.errors[?(@.field=='lastName')].code").value("TOO_LONG"))
        .andExpect(jsonPath("$.errors[?(@.field=='phone')].code").value("REQUIRED"))
        .andExpect(jsonPath("$.errors[?(@.field=='code')].code").value("REQUIRED"))
        .andExpect(jsonPath("$.errors[?(@.field=='language')].code").value("INVALID_LANGUAGE"));
    verifyNoInteractions(profiles);
  }

  @Test
  void aNameOf80CharactersIsAccepted() throws Exception {
    given(profiles.save(any(), any())).willReturn(dto(AccountStatus.ACTIVE));

    mvc.perform(
            authed(
                put("/me/profile"),
                "{\"firstName\": \""
                    + "x".repeat(80)
                    + "\", \"lastName\": \"Pop\","
                    + " \"phone\": \"+40721234567\", \"code\": \"123456\", \"ageConfirmed\": true}"))
        .andExpect(status().isOk());
  }

  @Test
  void aWrongCodeIs400WithItsOwnCode() throws Exception {
    Map<VerificationResult, String> expected =
        Map.of(
            VerificationResult.INVALID, "CODE_INVALID",
            VerificationResult.EXPIRED, "CODE_EXPIRED",
            VerificationResult.TOO_MANY_ATTEMPTS, "TOO_MANY_ATTEMPTS");
    for (Map.Entry<VerificationResult, String> entry : expected.entrySet()) {
      doThrow(ApiException.codeRejected(entry.getKey())).when(profiles).save(any(), any());

      mvc.perform(authed(put("/me/profile"), profileJson("")))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.code").value(entry.getValue()));
    }
  }

  @Test
  void aPhoneOfAnotherAccountIs409() throws Exception {
    given(profiles.save(any(), any())).willThrow(ApiException.phoneTaken());

    mvc.perform(authed(put("/me/profile"), profileJson("")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PHONE_ALREADY_USED"));
  }

  // GET /me/profile

  @Test
  void getProfileReturnsTheProfile() throws Exception {
    given(profiles.find(USER)).willReturn(Optional.of(dto(AccountStatus.ACTIVE)));

    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, TestAuth.bearer("sub")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.firstName").value("Ana"))
        .andExpect(jsonPath("$.status").value("active"));
  }

  @Test
  void getProfileWithoutProfileIs404() throws Exception {
    given(profiles.find(USER)).willReturn(Optional.empty());

    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, TestAuth.bearer("sub")))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("PROFILE_NOT_FOUND"));
  }

  @Test
  void aDeactivatedAccountIsRefusedByTheFilter() throws Exception {
    accounts.register("gone", UUID.randomUUID(), AccountStatus.DEACTIVATED);

    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, TestAuth.bearer("gone")))
        .andExpect(status().isForbidden());
    verifyNoInteractions(profiles);
  }

  @Test
  void anAccountWithoutSessionIsRefusedByTheFilter() throws Exception {
    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, TestAuth.bearer("stranger")))
        .andExpect(status().isForbidden());
  }
}
