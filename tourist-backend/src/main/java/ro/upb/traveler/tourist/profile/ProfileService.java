package ro.upb.traveler.tourist.profile;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.sms.PhoneNumbers;
import ro.upb.traveler.tourist.sms.SmsVerificationClient;
import ro.upb.traveler.tourist.sms.VerificationResult;

/** Completes and reads the profile of the signed-in tourist. */
@Service
class ProfileService {

  private final ProfileRepository profiles;
  private final ProfileWriter writer;
  private final SmsVerificationClient sms;

  ProfileService(ProfileRepository profiles, ProfileWriter writer, SmsVerificationClient sms) {
    this.profiles = profiles;
    this.writer = writer;
    this.sms = sms;
  }

  Optional<ProfileDto> find(UUID userId) {
    return profiles.findByUserId(userId).map(ProfileDto::of);
  }

  /**
   * Saves the profile after the code of the phone number is checked. Nothing is stored when the
   * code is wrong. A number of another account is refused before the code is checked, so the code
   * is not used up.
   *
   * @throws ApiException 400 for an invalid number or code, 409 if another account has the number
   */
  ProfileDto save(CurrentUser user, ProfileRequest request) {
    String phone = PhoneNumbers.normalize(request.phone()).orElseThrow(ApiException::invalidPhone);
    if (profiles.findUserIdByPhone(phone).filter(owner -> !owner.equals(user.id())).isPresent()) {
      throw ApiException.phoneTaken();
    }
    VerificationResult result = sms.checkCode(phone, request.code());
    if (result != VerificationResult.VALID) {
      throw ApiException.codeRejected(result);
    }
    return ProfileDto.of(writer.write(user.id(), request, phone));
  }
}
