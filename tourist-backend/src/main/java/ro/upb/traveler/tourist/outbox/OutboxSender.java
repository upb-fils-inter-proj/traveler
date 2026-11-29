package ro.upb.traveler.tourist.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.Event;
import ro.upb.traveler.tourist.adminclient.model.EventBatch;
import ro.upb.traveler.tourist.adminclient.model.EventBatchResult;
import ro.upb.traveler.tourist.adminclient.model.EventPayload;

/**
 * P2: every 5 seconds sends the unsent rows of {@code outbox_events}, at most 500, in one batch to
 * the admin backend (POST /internal/v1/events) and marks them as sent. ShedLock makes only one
 * instance run it, and the rows are read with {@code for update skip locked} as a second guard.
 *
 * <p>Reading, sending and marking happen in one transaction, and the rows are marked only after a
 * 200 answer whose counts add up to the batch. On any failure nothing is marked, a warning is
 * logged, and the next attempts are delayed: 10 s after the first failure, doubling up to 5
 * minutes, so an admin backend that is down is not hammered. The admin backend counts an event id
 * once, so sending a batch again after a lost answer is safe.
 *
 * <p>The events carry no user identity. A payload with a field that looks like a user identifier is
 * never sent: the batch fails with an error in the log (and stays unsent) until the row is fixed.
 */
@Component
public class OutboxSender {

  private static final Logger log = LoggerFactory.getLogger(OutboxSender.class);
  private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

  private final OutboxRepository outbox;
  private final InternalApi admin;
  private final ObjectMapper json;
  private final TransactionOperations tx;
  private final Clock clock;
  private final int batchSize;
  private final Duration baseBackoff;
  private final Duration maxBackoff;

  private int failures;
  private Instant retryAt = Instant.MIN;

  OutboxSender(
      OutboxRepository outbox,
      InternalApi admin,
      ObjectMapper json,
      TransactionOperations tx,
      Clock clock,
      @Value("${traveler.outbox.batch-size:500}") int batchSize,
      @Value("${traveler.outbox.backoff:10s}") Duration baseBackoff,
      @Value("${traveler.outbox.max-backoff:5m}") Duration maxBackoff) {
    this.outbox = outbox;
    this.admin = admin;
    this.json = json;
    this.tx = tx;
    this.clock = clock;
    this.batchSize = batchSize;
    this.baseBackoff = baseBackoff;
    this.maxBackoff = maxBackoff;
  }

  @Scheduled(fixedDelayString = "${traveler.outbox.interval:5s}")
  @SchedulerLock(name = "outbox-sender", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
  public void scheduled() {
    int sent = sendBatch();
    if (sent > 0) {
      log.debug("Outbox sent {} events", sent);
    }
  }

  /**
   * Sends one batch. Returns the number of events sent and marked, 0 when there is nothing to send,
   * a failure happened, or the sender is waiting after a failure.
   */
  public synchronized int sendBatch() {
    Instant now = clock.instant();
    if (now.isBefore(retryAt)) {
      return 0;
    }
    try {
      Integer sent = tx.execute(status -> sendInTransaction());
      failures = 0;
      retryAt = Instant.MIN;
      return sent == null ? 0 : sent;
    } catch (RuntimeException e) {
      failures++;
      Duration wait = backoff(failures);
      retryAt = now.plus(wait);
      if (e instanceof IdentityLeakException) {
        log.error("Outbox: {}. Nothing sent; retrying in {}", e.getMessage(), wait);
      } else {
        log.warn("Outbox: batch not sent ({}); retrying in {}", e.getMessage(), wait);
      }
      return 0;
    }
  }

  private int sendInTransaction() {
    List<OutboxEvent> rows = outbox.lockUnsent(batchSize);
    if (rows.isEmpty()) {
      return 0;
    }
    EventBatch batch = new EventBatch();
    for (OutboxEvent row : rows) {
      batch.addEventsItem(toContract(row));
    }
    EventBatchResult result = admin.postEvents(batch);
    if (result == null
        || result.getAccepted() == null
        || result.getDuplicates() == null
        || result.getAccepted() + result.getDuplicates() != rows.size()) {
      throw new IllegalStateException(
          "the admin backend answered "
              + (result == null ? "nothing" : result.getAccepted() + "+" + result.getDuplicates())
              + " for "
              + rows.size()
              + " events");
    }
    outbox.markSent(rows.stream().map(OutboxEvent::id).toList());
    return rows.size();
  }

  private Event toContract(OutboxEvent row) {
    Map<String, Object> payload;
    try {
      payload = json.readValue(row.payload(), MAP);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("event " + row.eventId() + " has an unreadable payload", e);
    }
    String identity = Anonymity.identityField(payload);
    if (identity != null) {
      throw new IdentityLeakException(
          "event " + row.eventId() + " has the field '" + identity + "' (user identity)");
    }
    return new Event()
        .eventId(row.eventId())
        .type(Event.TypeEnum.fromValue(row.type()))
        .occurredAt(row.createdAt().atOffset(ZoneOffset.UTC))
        .payload(json.convertValue(payload, EventPayload.class));
  }

  private Duration backoff(int failureCount) {
    Duration wait = baseBackoff;
    for (int i = 1; i < failureCount && wait.compareTo(maxBackoff) < 0; i++) {
      wait = wait.multipliedBy(2);
    }
    return wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait;
  }

  /** A payload that would send user identity to the statistics engine. */
  private static final class IdentityLeakException extends RuntimeException {
    IdentityLeakException(String message) {
      super(message);
    }
  }
}
