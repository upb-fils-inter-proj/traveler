package ro.upb.traveler.admin.testsupport;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ro.upb.traveler.admin.inbox.InboxRepository;

/** Keeps the inbox and the statistics counters in memory. */
public class InMemoryInboxRepository implements InboxRepository {

  public record Key(UUID attractionId, LocalDate day) {}

  public record RewardKey(UUID rewardId, UUID partnerId, LocalDate day) {}

  public record Redemptions(int count, int points) {}

  private final Set<UUID> eventIds = new HashSet<>();
  private final Set<UUID> knownAttractions = new HashSet<>();
  private final Set<UUID> knownRewards = new HashSet<>();
  private final Set<UUID> knownPartners = new HashSet<>();
  private final Map<Key, Integer> claims = new HashMap<>();
  private final Map<Key, Integer> inclusions = new HashMap<>();
  private final Map<LocalDate, Integer> generated = new HashMap<>();
  private final Map<LocalDate, Integer> completed = new HashMap<>();
  private final Map<RewardKey, Redemptions> redemptions = new HashMap<>();

  public synchronized void reset() {
    eventIds.clear();
    knownAttractions.clear();
    knownRewards.clear();
    knownPartners.clear();
    claims.clear();
    inclusions.clear();
    generated.clear();
    completed.clear();
    redemptions.clear();
  }

  public synchronized void knowAttraction(UUID id) {
    knownAttractions.add(id);
  }

  public synchronized void knowReward(UUID id) {
    knownRewards.add(id);
  }

  public synchronized void knowPartner(UUID id) {
    knownPartners.add(id);
  }

  public synchronized Set<UUID> eventIds() {
    return Set.copyOf(eventIds);
  }

  public synchronized int claims(UUID attractionId, LocalDate day) {
    return claims.getOrDefault(new Key(attractionId, day), 0);
  }

  public synchronized int routeInclusions(UUID attractionId, LocalDate day) {
    return inclusions.getOrDefault(new Key(attractionId, day), 0);
  }

  public synchronized int routesGenerated(LocalDate day) {
    return generated.getOrDefault(day, 0);
  }

  public synchronized int routesCompleted(LocalDate day) {
    return completed.getOrDefault(day, 0);
  }

  public synchronized Redemptions redemptions(UUID rewardId, UUID partnerId, LocalDate day) {
    return redemptions.getOrDefault(new RewardKey(rewardId, partnerId, day), new Redemptions(0, 0));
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

  /**
   * Redemptions counted for the reward at the store on that day (the count of {@link
   * #redemptions}).
   */
  public synchronized int redemptionCount(UUID rewardId, UUID partnerId, LocalDate day) {
    return redemptions(rewardId, partnerId, day).count();
  }

  /** Points counted for the reward at the store on that day. */
  public synchronized int pointsSpent(UUID rewardId, UUID partnerId, LocalDate day) {
    return redemptions(rewardId, partnerId, day).points();
  }

  @Override
  public synchronized int addRouteInclusions(Collection<UUID> attractionIds, LocalDate day) {
    int counted = 0;
    for (UUID id : attractionIds) {
      if (knownAttractions.contains(id)) {
        inclusions.merge(new Key(id, day), 1, Integer::sum);
        counted++;
      }
    }
    return counted;
  }

  @Override
  public synchronized void addRoute(boolean isCompleted, LocalDate day) {
    (isCompleted ? completed : generated).merge(day, 1, Integer::sum);
  }

  @Override
  public synchronized boolean addRedemption(
      UUID rewardId, UUID partnerId, int points, LocalDate day) {
    if (!knownRewards.contains(rewardId) || !knownPartners.contains(partnerId)) {
      return false;
    }
    redemptions.merge(
        new RewardKey(rewardId, partnerId, day),
        new Redemptions(1, points),
        (a, b) -> new Redemptions(a.count() + b.count(), a.points() + b.points()));
    return true;
  }
}
