package ro.upb.traveler.admin.attraction;

/**
 * Answer of PUT /admin/attractions/{id}/danger: the attraction as saved and what became of the call
 * to the tourist backend.
 */
public record DangerResponse(AttractionResponse attraction, Propagation propagation) {

  /**
   * @param status {@code immediate} when the tourist backend applied the flag in the call, {@code
   *     pending} when it could not be reached (it then picks the flag up from the catalogue within
   *     a minute)
   * @param affectedTourists tourists who got points and a push; null when pending
   * @param pointsAwarded points awarded by the call; null when pending
   */
  public record Propagation(String status, Integer affectedTourists, Integer pointsAwarded) {

    static Propagation immediate(int affectedTourists, int pointsAwarded) {
      return new Propagation("immediate", affectedTourists, pointsAwarded);
    }

    static Propagation pending() {
      return new Propagation("pending", null, null);
    }
  }
}
