package ro.upb.traveler.admin.serviceauth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Gets access tokens for calls to the other backend with the OAuth client-credentials grant, and
 * keeps the token until 30 seconds before it expires. The HTTP client given to it decides the
 * timeouts of the token call.
 */
public class ServiceTokenProvider {

  /** A token is replaced this long before it expires, so that it never expires on the way. */
  static final Duration EARLY_REFRESH = Duration.ofSeconds(30);

  /** The token is renewed in the background once this share of its lifetime has passed. */
  private static final double WARM_SHARE = 0.75;

  /** Wait before the background renewer tries again after a failure. */
  static final Duration RETRY_DELAY = Duration.ofSeconds(10);

  static final Duration MIN_DELAY = Duration.ofSeconds(5);

  /** Used when the endpoint does not say how long the token lives. */
  private static final long DEFAULT_LIFETIME_SECONDS = 60;

  private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);

  private final ServiceClientProperties properties;
  private final RestClient http;
  private final Clock clock;
  private final Object lock = new Object();
  private volatile CachedToken cached;

  public ServiceTokenProvider(ServiceClientProperties properties, RestClient http, Clock clock) {
    this.properties = properties;
    this.http = http;
    this.clock = clock;
  }

  /** False while the token URL, client id or secret is missing. */
  public boolean isConfigured() {
    return StringUtils.hasText(properties.tokenUri())
        && StringUtils.hasText(properties.clientId())
        && StringUtils.hasText(properties.clientSecret());
  }

  /** The cached token, or a new one when there is none or it expires within 30 seconds. */
  public String token() {
    CachedToken current = cached;
    if (current != null && current.isFresh(clock.instant())) {
      return current.value();
    }
    synchronized (lock) {
      current = cached;
      if (current != null && current.isFresh(clock.instant())) {
        return current.value();
      }
      return fetch();
    }
  }

  /**
   * Replaces the token the other backend refused with a new one. When another thread already did,
   * its token is returned and no second call is made.
   */
  public String refresh(String rejected) {
    synchronized (lock) {
      CachedToken current = cached;
      if (current != null
          && !current.value().equals(rejected)
          && current.isFresh(clock.instant())) {
        return current.value();
      }
      return fetch();
    }
  }

  /**
   * Gets a new token when there is none or the current one is past its renewal point (75% of its
   * lifetime, or earlier for short-lived tokens). It is meant for the background renewer, so that
   * requests normally find a fresh token and never wait for the token endpoint. Never throws: a
   * failure is logged without detail of the request, and {@link #token()} still fetches lazily.
   *
   * @return how long to wait before calling this again
   */
  public Duration refreshAhead() {
    try {
      synchronized (lock) {
        CachedToken current = cached;
        if (current == null || !clock.instant().isBefore(current.warmAt())) {
          fetch();
        }
      }
    } catch (RuntimeException e) {
      log.warn("Could not renew the service token ahead of time: {}", e.getMessage());
      return RETRY_DELAY;
    }
    return untilRenewal();
  }

  /** Time until the cached token is due for renewal, never less than {@link #MIN_DELAY}. */
  Duration untilRenewal() {
    CachedToken current = cached;
    if (current == null) {
      return RETRY_DELAY;
    }
    Duration wait = Duration.between(clock.instant(), current.warmAt());
    return wait.compareTo(MIN_DELAY) < 0 ? MIN_DELAY : wait;
  }

  private String fetch() {
    if (!isConfigured()) {
      throw new ServiceTokenException(
          "The service client is not configured (traveler.service-client.*)");
    }
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", properties.clientId());
    form.add("client_secret", properties.clientSecret());
    TokenResponse response;
    try {
      response =
          http.post()
              .uri(properties.tokenUri())
              .contentType(MediaType.APPLICATION_FORM_URLENCODED)
              .accept(MediaType.APPLICATION_JSON)
              .body(form)
              .retrieve()
              .body(TokenResponse.class);
    } catch (RestClientException e) {
      // The message has no client secret: it is only in the request body.
      throw new ServiceTokenException(
          "The token endpoint did not give a token: " + e.getMessage(), e);
    }
    if (response == null || !StringUtils.hasText(response.accessToken())) {
      throw new ServiceTokenException("The token endpoint answered without an access token");
    }
    long lifetime = response.expiresIn() != null ? response.expiresIn() : DEFAULT_LIFETIME_SECONDS;
    Instant refreshAt = clock.instant().plusSeconds(lifetime).minus(EARLY_REFRESH);
    long warmAfter = Math.min((long) (lifetime * WARM_SHARE), Math.max(0, lifetime - 40));
    Instant warmAt = clock.instant().plusSeconds(warmAfter);
    cached = new CachedToken(response.accessToken(), refreshAt, warmAt);
    log.debug("Got a new service token, valid for {} s", lifetime);
    return response.accessToken();
  }

  private record CachedToken(String value, Instant refreshAt, Instant warmAt) {
    boolean isFresh(Instant now) {
      return now.isBefore(refreshAt);
    }
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record TokenResponse(
      @JsonProperty("access_token") String accessToken,
      @JsonProperty("expires_in") Long expiresIn) {}
}
