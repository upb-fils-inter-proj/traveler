package ro.upb.traveler.tourist.internal;

import java.util.UUID;

/** No tourist account with this id: 404 APP_USER_NOT_FOUND. */
class AppUserNotFoundException extends RuntimeException {

  AppUserNotFoundException(UUID id) {
    super("No account with this id.");
  }
}
