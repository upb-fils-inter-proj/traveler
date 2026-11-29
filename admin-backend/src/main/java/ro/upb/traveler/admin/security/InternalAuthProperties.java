package ro.upb.traveler.admin.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Validation of the service tokens on /internal/**: exact issuer, JWKS URL and audience of the
 * "traveler-tourist-backend" provider in authentik. {@code permitAll} switches the check off for
 * local development; it is off by default and no deployment sets it.
 */
@ConfigurationProperties("traveler.internal-auth")
public record InternalAuthProperties(
    boolean permitAll, String issuer, String jwkSetUri, String audience) {}
