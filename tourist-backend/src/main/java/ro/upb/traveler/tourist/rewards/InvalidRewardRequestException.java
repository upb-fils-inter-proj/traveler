package ro.upb.traveler.tourist.rewards;

/** A malformed request of the reward endpoints; answered as 400. */
class InvalidRewardRequestException extends RuntimeException {

  InvalidRewardRequestException(String message) {
    super(message);
  }
}
