package ro.upb.traveler.admin.inbox;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Receives the event batches of the tourist backend and builds the summary tables of the statistics
 * (P3). The whole batch is checked first; then, in one transaction, the id of every event is
 * recorded and the counters are updated for the events seen for the first time. An id that is
 * already recorded is a duplicate and changes nothing, so a batch sent twice is counted once.
 *
 * <p>The spec describes an hourly job (P3, {@code aggregateHour}). The counters are updated here,
 * at receive time, instead: {@code inbox_events} keeps only the id, type and time of an event (no
 * payload, so no attraction, reward or partner), so an hourly job would have nothing to group. The
 * payload is only available while the batch is processed. Doing it in the same transaction as the
 * inbox insert also makes the counters exact (an event is counted if and only if its id is
 * recorded) and the statistics current instead of up to one hour late. The cost is one small upsert
 * per event, at most 500 per batch.
 *
 * <p>Events that point to something the admin database does not know (an attraction, reward or
 * store that is missing, a payload without the fields) are recorded and skipped with a warning, so
 * one such event never makes the tourist backend resend a batch forever.
 */
@Service
public class InboxService {

  public static final int MAX_BATCH = 500;

  /** The statistics use the calendar day of Romania. */
  static final ZoneId STATS_ZONE = ZoneId.of("Europe/Bucharest");

  private static final Logger log = LoggerFactory.getLogger(InboxService.class);

  private final InboxRepository inbox;
  private final TransactionOperations tx;

  InboxService(InboxRepository inbox, TransactionOperations tx) {
    this.inbox = inbox;
    this.tx = tx;
  }

  /**
   * @throws InvalidEventException when the batch is empty or above {@value #MAX_BATCH} events, or
   *     an event has no valid payload for its type or carries user identity
   */
  public BatchResult process(List<InboxEvent> events) {
    validate(events);
    return tx.execute(status -> record(events));
  }

  private BatchResult record(List<InboxEvent> events) {
    int accepted = 0;
    int duplicates = 0;
    for (InboxEvent event : events) {
      if (!inbox.record(event.eventId(), event.type())) {
        duplicates++;
        continue;
      }
      accepted++;
      aggregate(event);
    }
    return new BatchResult(accepted, duplicates);
  }

  private void aggregate(InboxEvent event) {
    LocalDate day = event.occurredAt().atZone(STATS_ZONE).toLocalDate();
    Map<String, Object> payload = event.payload();
    switch (event.type()) {
      case "claim" -> {
        UUID attraction = UUID.fromString(payload.get("attractionId").toString());
        if (!inbox.addClaim(attraction, day)) {
          // The id stays recorded, so a resend does not come back as a new event.
          log.warn("Claim event {} is for an unknown attraction {}", event.eventId(), attraction);
        }
      }
      case "route_generated" -> {
        inbox.addRoute(false, day);
        Set<UUID> attractions = attractionIds(payload.get("attractionIds"));
        int counted = inbox.addRouteInclusions(attractions, day);
        if (counted < attractions.size()) {
          log.warn(
              "Route event {} named {} attractions, {} are known",
              event.eventId(),
              attractions.size(),
              counted);
        }
      }
      case "route_completed" -> inbox.addRoute(true, day);
      case "redemption" -> {
        UUID reward = uuid(payload.get("rewardId"));
        UUID partner = uuid(payload.get("partnerId"));
        Integer points = points(payload.get("points"));
        if (reward == null || partner == null || points == null) {
          log.warn(
              "Redemption event {} has no valid rewardId, partnerId and points", event.eventId());
        } else if (!inbox.addRedemption(reward, partner, points, day)) {
          log.warn(
              "Redemption event {} is for an unknown reward {} or store {}",
              event.eventId(),
              reward,
              partner);
        }
      }
      default -> {
        // Not a statistics event; it stays recorded.
      }
    }
  }

  /** The valid, distinct ids of a list, in id order; anything else gives an empty set. */
  private static Set<UUID> attractionIds(Object value) {
    Set<UUID> ids = new TreeSet<>();
    if (value instanceof Collection<?> items) {
      for (Object item : items) {
        UUID id = uuid(item);
        if (id != null) {
          ids.add(id);
        }
      }
    }
    return ids;
  }

  private static UUID uuid(Object value) {
    if (value == null) {
      return null;
    }
    try {
      return UUID.fromString(value.toString());
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static Integer points(Object value) {
    if (value instanceof Number n
        && n.doubleValue() == Math.rint(n.doubleValue())
        && n.longValue() >= 0
        && n.longValue() <= Integer.MAX_VALUE) {
      return n.intValue();
    }
    return null;
  }

  private static void validate(List<InboxEvent> events) {
    if (events.isEmpty()) {
      throw new InvalidEventException("The batch has no events.");
    }
    if (events.size() > MAX_BATCH) {
      throw new InvalidEventException("The batch has more than " + MAX_BATCH + " events.");
    }
    for (InboxEvent event : events) {
      String identity = Anonymity.identityField(event.payload());
      if (identity != null) {
        throw new InvalidEventException(
            "Event " + event.eventId() + " has the field '" + identity + "': no user identity.");
      }
      if ("claim".equals(event.type())) {
        validateClaim(event);
      }
    }
  }

  private static void validateClaim(InboxEvent event) {
    Map<String, Object> payload = event.payload();
    Object attraction = payload.get("attractionId");
    Object points = payload.get("points");
    if (attraction == null || points == null) {
      throw new InvalidEventException(
          "Claim event " + event.eventId() + " needs attractionId and points.");
    }
    try {
      UUID.fromString(attraction.toString());
    } catch (IllegalArgumentException e) {
      throw new InvalidEventException(
          "Claim event " + event.eventId() + " has an invalid attractionId.");
    }
  }
}
