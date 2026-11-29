package ro.upb.traveler.admin.reward;

import java.time.Instant;
import java.util.UUID;

/** A reward taken away from a store, with the reason. */
public record Removal(
    UUID rewardId,
    String rewardTitle,
    UUID partnerId,
    String storeName,
    String reason,
    Instant removedAt,
    UUID removedBy) {}
