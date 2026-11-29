package ro.upb.traveler.admin.security;

import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Decoder of the service tokens on /internal/**. A wrapper and not a {@link JwtDecoder} bean, so
 * that the decoder of the user tokens stays the only one for the main chain.
 */
public record InternalJwtDecoder(JwtDecoder decoder) {}
