package ro.upb.traveler.tourist.serviceauth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The OAuth client of this backend in authentik ("traveler-tourist-backend"): where to ask for a
 * token (client-credentials grant) and the client id and secret. Without a secret no token is
 * requested and calls to the admin backend carry no Authorization header.
 */
@ConfigurationProperties("traveler.service-client")
public record ServiceClientProperties(String tokenUri, String clientId, String clientSecret) {}
