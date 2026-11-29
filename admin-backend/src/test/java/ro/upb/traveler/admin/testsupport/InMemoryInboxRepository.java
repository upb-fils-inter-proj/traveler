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

  private final Set<UUID> eventIds = new HashSet<>();
  private final Set<UUID> knownAttractions = new HashSet<>();
  private final Map<Key, Integer> claims = new HashMap<>();

  public synchronized void reset() {
    eventIds.clear();
    knownAttractions.clear();
    claims.clear();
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
}
