package ro.upb.traveler.tourist.attractions;

import java.time.Instant;
import java.util.UUID;

/** Answer of {@code POST /claims}: the points of the claim and the balance after it. */
record ClaimResult(UUID attractionId, int pointsAwarded, int pointsBalance, Instant claimedAt) {}
