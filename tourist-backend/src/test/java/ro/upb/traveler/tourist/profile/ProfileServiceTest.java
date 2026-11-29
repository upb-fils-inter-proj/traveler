package ro.upb.traveler.tourist.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ro.upb.traveler.tourist.auth.AccountStatus;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.sms.SmsVerificationClient;
import ro.upb.traveler.tourist.sms.VerificationResult;

class ProfileServiceTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final CurrentUser USER = new CurrentUser(USER_ID, AccountStatus.PROFILE_PENDING);
  private static final String PHONE = "+40721234567";

  private final ProfileRepository profiles = mock(ProfileRepository.class);
  private final ProfileWriter writer = mock(ProfileWriter.class);
  private final SmsVerificationClient sms = mock(SmsVerificationClient.class);
  private final ProfileService service = new ProfileService(profiles, writer, sms);

  private static ProfileRequest request(String phone) {
    return new ProfileRequest("Ana", "Pop", phone, "123456", true, "en");
  }

  private static UserProfile saved() {
    return new UserProfile(
        USER_ID, "Ana", "Pop", PHONE, Instant.now(), Instant.now(), "en", 0, AccountStatus.ACTIVE);
  }

  @Test
  void aValidCodeSavesTheProfileWithTheNormalisedPhone() {
    given(sms.checkCode(PHONE, "123456")).willReturn(VerificationResult.VALID);
    ProfileRequest request = request("0721 234 567");
    given(writer.write(USER_ID, request, PHONE)).willReturn(saved());

    ProfileDto dto = service.save(USER, request);

    assertThat(dto)
        .isEqualTo(new ProfileDto(USER_ID, "Ana", "Pop", PHONE, "en", 0, AccountStatus.ACTIVE));
  }

  @ParameterizedTest
  @CsvSource({
    "INVALID,CODE_INVALID",
    "EXPIRED,CODE_EXPIRED",
    "TOO_MANY_ATTEMPTS,TOO_MANY_ATTEMPTS"
  })
  void aRejectedCodeIs400AndNothingIsStored(VerificationResult result, String code) {
    given(sms.checkCode(PHONE, "123456")).willReturn(result);

    assertThatThrownBy(() -> service.save(USER, request(PHONE)))
        .isInstanceOfSatisfying(
            ApiException.class,
            e -> {
              assertThat(e.status().value()).isEqualTo(400);
              assertThat(e.code()).isEqualTo(code);
            });
    verifyNoInteractions(writer);
  }

  @Test
  void aPhoneOfAnotherAccountIs409BeforeTheCodeIsUsedUp() {
    given(profiles.findUserIdByPhone(PHONE)).willReturn(Optional.of(UUID.randomUUID()));

    assertThatThrownBy(() -> service.save(USER, request(PHONE)))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.status().value()).isEqualTo(409));
    verifyNoInteractions(sms, writer);
  }

  @Test
  void theOwnPhoneIsAccepted() {
    given(profiles.findUserIdByPhone(PHONE)).willReturn(Optional.of(USER_ID));
    given(sms.checkCode(PHONE, "123456")).willReturn(VerificationResult.VALID);
    given(writer.write(any(), any(), any())).willReturn(saved());

    service.save(USER, request(PHONE));

    verify(writer).write(USER_ID, request(PHONE), PHONE);
  }

  @Test
  void aConflictWhileWritingIsPassedOn() {
    given(sms.checkCode(PHONE, "123456")).willReturn(VerificationResult.VALID);
    given(writer.write(any(), any(), any())).willThrow(ApiException.phoneTaken());

    assertThatThrownBy(() -> service.save(USER, request(PHONE)))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.status().value()).isEqualTo(409));
  }

  @Test
  void anInvalidPhoneIs400AndNoCodeIsChecked() {
    assertThatThrownBy(() -> service.save(USER, request("not a phone")))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.status().value()).isEqualTo(400));
    verifyNoInteractions(sms, writer);
  }

  @Test
  void findReturnsTheProfileOrEmpty() {
    given(profiles.findByUserId(USER_ID)).willReturn(Optional.of(saved()));

    assertThat(service.find(USER_ID)).map(ProfileDto::firstName).contains("Ana");
    assertThat(service.find(UUID.randomUUID())).isEmpty();
  }
}
