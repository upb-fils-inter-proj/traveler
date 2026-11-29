package ro.upb.traveler.tourist.outbox;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Keeps the outbox rows in memory; a row is unsent until markSent is called. */
final class InMemoryOutbox implements OutboxRepository {

  private final List<OutboxEvent> rows = new ArrayList<>();
  private final Set<Long> sent = new HashSet<>();
  private long nextId = 1;

  OutboxEvent add(String type, String payload) {
    OutboxEvent event =
        new OutboxEvent(
            nextId++, UUID.randomUUID(), type, payload, Instant.parse("2026-11-29T10:00:00Z"));
    rows.add(event);
    return event;
  }

  OutboxEvent addClaim() {
    return add(
        "claim",
        "{\"attractionId\":\""
            + UUID.randomUUID()
            + "\",\"points\":10,"
            + "\"claimedAt\":\"2026-11-29T10:00:00Z\"}");
  }

  Set<Long> sentIds() {
    return Set.copyOf(sent);
  }

  int unsent() {
    return (int) rows.stream().filter(r -> !sent.contains(r.id())).count();
  }

  @Override
  public List<OutboxEvent> lockUnsent(int limit) {
    return rows.stream().filter(r -> !sent.contains(r.id())).limit(limit).toList();
  }

  @Override
  public void markSent(Collection<Long> ids) {
    sent.addAll(ids);
  }
}
