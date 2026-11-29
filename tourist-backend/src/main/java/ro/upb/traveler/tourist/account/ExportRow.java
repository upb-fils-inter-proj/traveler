package ro.upb.traveler.tourist.account;

import java.time.Instant;
import java.util.UUID;

/** A row of data_exports. */
record ExportRow(
    UUID id,
    UUID userId,
    String status,
    Instant requestedAt,
    Instant completedAt,
    Instant expiresAt,
    String fileKey) {

  boolean isExpired(Instant now) {
    return expiresAt != null && !expiresAt.isAfter(now);
  }
}
