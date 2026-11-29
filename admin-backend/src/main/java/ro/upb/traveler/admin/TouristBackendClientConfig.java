package ro.upb.traveler.admin;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.admin.resilience.Breakers;
import ro.upb.traveler.admin.resilience.CircuitBreakerInterceptor;
import ro.upb.traveler.admin.serviceauth.ServiceTokenInterceptor;
import ro.upb.traveler.admin.touristclient.ApiClient;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.api.StatusApi;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;

/**
 * Client for the internal API of the tourist backend, generated from api/tourist-internal-api.yaml.
 * Every call carries a service token of the "traveler-admin-backend" client of authentik, has a
 * connect and a read timeout, and goes through the "touristBackend" circuit breaker: while it is
 * open the calls fail at once ({@code CallNotPermittedException}, answered as 502). One API client
 * serves the four generated APIs.
 */
@Configuration
public class TouristBackendClientConfig {

  @Bean
  public ApiClient touristBackendApiClient(
      RestClient.Builder builder,
      @Value("${traveler.tourist-backend.base-url}") String baseUrl,
      @Value("${traveler.tourist-backend.connect-timeout}") Duration connectTimeout,
      @Value("${traveler.tourist-backend.read-timeout}") Duration readTimeout,
      ServiceTokenInterceptor serviceToken,
      CircuitBreakerRegistry breakers) {
    ClientHttpRequestFactory requestFactory =
        ClientHttpRequestFactoryBuilder.detect()
            .build(
                ClientHttpRequestFactorySettings.defaults()
                    .withConnectTimeout(connectTimeout)
                    .withReadTimeout(readTimeout));
    return new ApiClient(
        builder
            .baseUrl(baseUrl)
            .requestFactory(requestFactory)
            // First, so that a service token that cannot be fetched counts as a failure.
            .requestInterceptor(
                new CircuitBreakerInterceptor(breakers.circuitBreaker(Breakers.TOURIST_BACKEND)))
            .requestInterceptor(serviceToken)
            .build());
  }

  @Bean
  StatusApi touristStatusApi(ApiClient touristBackendApiClient) {
    return new StatusApi(touristBackendApiClient);
  }

  @Bean
  AttractionsApi touristAttractionsApi(ApiClient touristBackendApiClient) {
    return new AttractionsApi(touristBackendApiClient);
  }

  @Bean
  VouchersApi touristVouchersApi(ApiClient touristBackendApiClient) {
    return new VouchersApi(touristBackendApiClient);
  }

  @Bean
  AppUsersApi touristAppUsersApi(ApiClient touristBackendApiClient) {
    return new AppUsersApi(touristBackendApiClient);
  }
}
