package ro.upb.traveler.tourist.outbox;

import java.time.Instant;
import java.util.UUID;

/** A row of outbox_events; the payload is JSON without user identity. */
public record OutboxEvent(long id, UUID eventId, String type, String payload, Instant createdAt) {}
