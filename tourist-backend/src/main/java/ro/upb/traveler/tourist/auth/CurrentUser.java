package ro.upb.traveler.tourist.auth;

import java.util.UUID;

/**
 * The tourist who sent the request. Controllers take it as a method parameter. It is only available
 * on requests that passed AccountStatusFilter, so the account is never deactivated.
 *
 * <p>Every account is a tourist: partners and staff use the admin backend.
 */
public record CurrentUser(UUID id, AccountStatus status) {}
