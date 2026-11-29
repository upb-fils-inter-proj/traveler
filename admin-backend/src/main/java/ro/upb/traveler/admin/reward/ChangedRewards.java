package ro.upb.traveler.admin.reward;

import java.util.List;

/** The rewards changed since a version, with the highest version in the table. */
public record ChangedRewards(long version, List<WithLocations> rewards) {

  /** A reward with its active locations (active assignments at active stores). */
  public record WithLocations(Reward reward, List<RewardLocation> locations) {}
}
