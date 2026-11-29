package ro.upb.traveler.admin.testsupport;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ro.upb.traveler.admin.inbox.InboxRepository;

/** Keeps the inbox and the claim counters in memory. */
public class InMemoryInboxRepository implements InboxRepository {

  public record Key(UUID attractionId, LocalDate day) {}

  public record RedemptionKey(UUID rewardId, UUID partnerId, LocalDate day) {}

  private final Set<UUID> eventIds = new HashSet<>();
  private final Set<UUID> knownAttractions = new HashSet<>();
  private final Map<Key, Integer> claims = new HashMap<>();
  private final Map<RedemptionKey, int[]> redemptions = new HashMap<>();
  private final Set<UUID> knownRewards = new HashSet<>();
  private final Set<UUID> knownPartners = new HashSet<>();

  public synchronized void reset() {
    eventIds.clear();
    knownAttractions.clear();
    claims.clear();
    redemptions.clear();
    knownRewards.clear();
    knownPartners.clear();
  }

  public synchronized void knowAttraction(UUID id) {
    knownAttractions.add(id);
  }

  public synchronized Set<UUID> eventIds() {
    return Set.copyOf(eventIds);
  }

  public synchronized int claims(UUID attractionId, LocalDate day) {
    return claims.getOrDefault(new Key(attractionId, day), 0);
  }

  @Override
  public synchronized boolean record(UUID eventId, String type) {
    return eventIds.add(eventId);
  }

  @Override
  public synchronized boolean addClaim(UUID attractionId, LocalDate day) {
    if (!knownAttractions.contains(attractionId)) {
      return false;
    }
    claims.merge(new Key(attractionId, day), 1, Integer::sum);
    return true;
  }

  public synchronized void knowReward(UUID rewardId, UUID partnerId) {
    knownRewards.add(rewardId);
    knownPartners.add(partnerId);
  }

  /** Redemptions counted for the reward at the store on that day. */
  public synchronized int redemptions(UUID rewardId, UUID partnerId, LocalDate day) {
    int[] row = redemptions.get(new RedemptionKey(rewardId, partnerId, day));
    return row == null ? 0 : row[0];
  }

  /** Points counted for the reward at the store on that day. */
  public synchronized int pointsSpent(UUID rewardId, UUID partnerId, LocalDate day) {
    int[] row = redemptions.get(new RedemptionKey(rewardId, partnerId, day));
    return row == null ? 0 : row[1];
  }

  @Override
  public synchronized boolean addRedemption(
      UUID rewardId, UUID partnerId, int points, LocalDate day) {
    if (!knownRewards.contains(rewardId) || !knownPartners.contains(partnerId)) {
      return false;
    }
    int[] row =
        redemptions.computeIfAbsent(new RedemptionKey(rewardId, partnerId, day), k -> new int[2]);
    row[0]++;
    row[1] += points;
    return true;
  }
}
