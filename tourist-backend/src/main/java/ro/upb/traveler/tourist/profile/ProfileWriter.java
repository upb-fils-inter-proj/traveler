package ro.upb.traveler.tourist.profile;

import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ro.upb.traveler.tourist.auth.AuthService;

/** Saves the profile and activates the account in one transaction. */
@Service
class ProfileWriter {

  private final ProfileRepository profiles;
  private final AuthService auth;

  ProfileWriter(ProfileRepository profiles, AuthService auth) {
    this.profiles = profiles;
    this.auth = auth;
  }

  /**
   * Inserts or updates the profile (phone and age confirmed now), moves the account from
   * profile_pending to active, and after the commit forgets the cached status so the next request
   * sees the new one.
   *
   * @throws ApiException 409 when another profile has the phone number
   */
  @Transactional
  UserProfile write(UUID userId, ProfileRequest request, String phoneE164) {
    try {
      profiles.upsert(
          userId, request.firstName(), request.lastName(), phoneE164, request.language());
    } catch (DuplicateKeyException e) {
      throw ApiException.phoneTaken();
    }
    profiles.activate(userId);
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            auth.evictStatus(userId);
          }
        });
    return profiles.findByUserId(userId).orElseThrow();
  }
}
