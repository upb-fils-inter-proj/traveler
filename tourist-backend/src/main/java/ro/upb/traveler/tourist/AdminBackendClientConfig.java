package ro.upb.traveler.tourist;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.adminclient.ApiClient;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.resilience.Breakers;
import ro.upb.traveler.tourist.resilience.CircuitBreakerInterceptor;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenInterceptor;

/**
 * Client for the internal API of the admin backend, generated from api/internal-api.yaml. Every
 * call carries a service token of the "traveler-tourist-backend" client of authentik, has a connect
 * and a read timeout, and goes through the "adminBackend" circuit breaker: while it is open the
 * calls fail at once and the catalogue and the rewards are served from their last copy.
 */
@Configuration
public class AdminBackendClientConfig {

  @Bean
  public InternalApi adminBackendInternalApi(
      RestClient.Builder builder,
      @Value("${traveler.admin-backend.base-url}") String baseUrl,
      @Value("${traveler.admin-backend.connect-timeout:500ms}") Duration connectTimeout,
      @Value("${traveler.admin-backend.read-timeout:1s}") Duration readTimeout,
      ServiceTokenInterceptor serviceToken,
      CircuitBreakerRegistry breakers) {
    // Short timeouts: the app gives up on a request after 3 seconds, and the catalogue and the
    // rewards must answer within 2 seconds from their last copy when the admin backend is slow
    // (connect plus read stay under 2 seconds).
    ClientHttpRequestFactory requestFactory =
        ClientHttpRequestFactoryBuilder.detect()
            .build(
                ClientHttpRequestFactorySettings.defaults()
                    .withConnectTimeout(connectTimeout)
                    .withReadTimeout(readTimeout));
    return new InternalApi(
        new ApiClient(
            builder
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                // First, so that a service token that cannot be fetched counts as a failure.
                .requestInterceptor(
                    new CircuitBreakerInterceptor(breakers.circuitBreaker(Breakers.ADMIN_BACKEND)))
                .requestInterceptor(serviceToken)
                .build()));
  }
}
