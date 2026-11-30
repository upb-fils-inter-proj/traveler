package ro.upb.traveler.tourist.attractions;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.Feature;
import ro.upb.traveler.tourist.features.RequiresFeature;

/** QR check-in: claims an attraction with its QR token and the current position. */
@RestController
class ClaimController {

  private final ClaimService claims;

  ClaimController(ClaimService claims) {
    this.claims = claims;
  }

  @PostMapping("/claims")
  @RequiresFeature(Feature.CHECKIN)
  @ResponseStatus(HttpStatus.CREATED)
  ClaimResult claim(CurrentUser user, @RequestBody ClaimRequest request) {
    return claims.claim(user, request);
  }
}
