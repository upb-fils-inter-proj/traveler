package ro.upb.traveler.tourist.account;

import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.adminclient.ApiClient;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenInterceptor;

/**
 * Calls {@code DELETE /internal/v1/identities/{subject}} of the admin backend with the service
 * token of this backend. It has its own client, without the "adminBackend" circuit breaker and with
 * a longer read timeout: authentik may need a few seconds to delete a user, and a slow deletion
 * must not count as a failure that switches off the catalogue and the rewards. The job runs once a
 * day, so there is no load to protect the admin backend from.
 */
@Component
class AdminIdentityEraser implements IdentityEraser {

  private final InternalApi api;

  @Autowired
  AdminIdentityEraser(
      RestClient.Builder builder,
      @Value("${traveler.admin-backend.base-url}") String baseUrl,
      @Value("${traveler.admin-backend.connect-timeout:500ms}") Duration connectTimeout,
      @Value("${traveler.account.identity-deletion-read-timeout:15s}") Duration readTimeout,
      ServiceTokenInterceptor serviceToken) {
    this(
        builder
            .baseUrl(baseUrl)
            .requestFactory(
                ClientHttpRequestFactoryBuilder.detect()
                    .build(
                        ClientHttpRequestFactorySettings.defaults()
                            .withConnectTimeout(connectTimeout)
                            .withReadTimeout(readTimeout)))
            .requestInterceptor(serviceToken)
            .build());
  }

  /** For tests: a client that is already built. */
  AdminIdentityEraser(RestClient client) {
    this.api = new InternalApi(new ApiClient(client));
  }

  @Override
  public Result delete(String subject) {
    UUID uuid;
    try {
      uuid = UUID.fromString(subject);
    } catch (IllegalArgumentException e) {
      // Not the uuid of an authentik user (an old test token): nothing to delete there.
      return Result.REFUSED;
    }
    try {
      api.deleteTouristIdentity(uuid);
      return Result.DELETED;
    } catch (HttpClientErrorException e) {
      // 409: staff or protected, 400: not a uuid. Never retried. Other 4xx (401, 403: token or
      // permission problem) are a failure to fix, so they are retried and show in the logs.
      if (e.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)
          || e.getStatusCode().isSameCodeAs(HttpStatus.BAD_REQUEST)) {
        return Result.REFUSED;
      }
      throw e;
    }
  }
}
