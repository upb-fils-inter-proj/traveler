package ro.upb.traveler.tourist.push;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.attractions.InvalidRequestException;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** The push token of the device of the signed-in tourist. */
@RestController
class DeviceTokenController {

  static final int MAX_TOKEN_LENGTH = 4096;

  private final DeviceTokenRepository tokens;

  DeviceTokenController(DeviceTokenRepository tokens) {
    this.tokens = tokens;
  }

  /**
   * Registers or refreshes the token (upsert by token). Platform {@code android} or {@code ios}.
   */
  @PutMapping("/me/device-token")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void register(CurrentUser user, @RequestBody DeviceTokenRequest request) {
    if (request == null
        || request.platform() == null
        || !(request.platform().equals("android") || request.platform().equals("ios"))) {
      throw new InvalidRequestException("platform must be android or ios");
    }
    String token = request.token();
    if (token == null || token.isBlank()) {
      throw new InvalidRequestException("token is required");
    }
    if (token.length() > MAX_TOKEN_LENGTH) {
      throw new InvalidRequestException("token must have at most 4096 characters");
    }
    tokens.upsert(user.id(), request.platform(), token);
  }

  /** On sign-out. 204 also when the token was not registered. */
  @DeleteMapping("/me/device-token")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void unregister(CurrentUser user, @RequestParam String token) {
    tokens.delete(user.id(), token);
  }
}
