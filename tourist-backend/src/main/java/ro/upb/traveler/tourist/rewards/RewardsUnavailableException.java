package ro.upb.traveler.tourist.rewards;

/** The admin backend cannot be reached and no copy of the rewards is cached; answered as 503. */
class RewardsUnavailableException extends RuntimeException {

  RewardsUnavailableException(Throwable cause) {
    super("The rewards are not available right now", cause);
  }
}
