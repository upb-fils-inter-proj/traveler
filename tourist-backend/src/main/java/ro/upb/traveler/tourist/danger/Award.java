package ro.upb.traveler.tourist.danger;

import java.util.UUID;

/** The points a tourist got for a flagged stop. */
record Award(UUID userId, int points) {}
