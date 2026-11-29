package ro.upb.traveler.tourist.auth;

import java.util.UUID;

/** A row of app_users, with whether the user has a profile. */
record AppUser(UUID id, AccountStatus status, boolean hasProfile) {}
