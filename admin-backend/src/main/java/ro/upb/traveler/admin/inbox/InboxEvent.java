package ro.upb.traveler.admin.inbox;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** An anonymous event sent by the tourist backend. */
public record InboxEvent(
    UUID eventId, String type, Instant occurredAt, Map<String, Object> payload) {}
