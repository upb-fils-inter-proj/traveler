package ro.upb.traveler.admin.inbox;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Receives the event batches of the tourist backend (P3, first part). The whole batch is checked
 * first; then, in one transaction, the id of every event is recorded and the statistics are updated
 * for the events seen for the first time. An id that is already recorded is a duplicate and changes
 * nothing, so a batch sent twice is counted once.
 *
 * <p>TODO(P3): the hourly aggregation of the spec (route inclusions, a high-water mark) is not
 * built. The claims of an attraction and the redemptions of a reward at a store (for the statistics
 * of a partner, US-08) are counted per day, as the events arrive.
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
      if ("claim".equals(event.type())) {
        UUID attraction = UUID.fromString(event.payload().get("attractionId").toString());
        LocalDate day = event.occurredAt().atZone(STATS_ZONE).toLocalDate();
        if (!inbox.addClaim(attraction, day)) {
          // The id stays recorded, so a resend does not come back as a new event.
          log.warn("Claim event {} is for an unknown attraction {}", event.eventId(), attraction);
        }
      }
      if ("redemption".equals(event.type())) {
        countRedemption(event);
      }
      // route_generated and route_completed are only recorded for now.
    }
    return new BatchResult(accepted, duplicates);
  }

  /**
   * Counts a redemption for the statistics of the store. An event without a valid reward, store or
   * points is only recorded.
   */
  private void countRedemption(InboxEvent event) {
    Map<String, Object> payload = event.payload();
    try {
      UUID reward = UUID.fromString(String.valueOf(payload.get("rewardId")));
      UUID partner = UUID.fromString(String.valueOf(payload.get("partnerId")));
      int points = Integer.parseInt(String.valueOf(payload.get("points")));
      LocalDate day = event.occurredAt().atZone(STATS_ZONE).toLocalDate();
      if (points < 0 || !inbox.addRedemption(reward, partner, points, day)) {
        log.warn("Redemption event {} is for an unknown reward or store", event.eventId());
      }
    } catch (IllegalArgumentException e) {
      log.warn("Redemption event {} has no valid rewardId, partnerId and points", event.eventId());
    }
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
