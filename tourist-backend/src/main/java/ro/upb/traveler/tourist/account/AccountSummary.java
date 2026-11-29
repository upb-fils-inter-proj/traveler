package ro.upb.traveler.tourist.account;

import java.time.Instant;
import java.util.UUID;

/** What an administrator sees of a tourist account: no email, no full phone number, no points. */
public record AccountSummary(
    UUID id,
    String status,
    Instant createdAt,
    Instant lastLoginAt,
    String firstName,
    String lastName,
    String phoneMasked) {}
