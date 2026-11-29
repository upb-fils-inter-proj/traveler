package ro.upb.traveler.tourist.auth;

import java.util.UUID;

/** Answer of POST /auth/session. */
public record SessionDto(UUID userId, AccountStatus status, boolean profileComplete) {}
