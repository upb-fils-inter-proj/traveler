package ro.upb.traveler.tourist;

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

/** Client for the internal API of the admin backend, generated from api/internal-api.yaml. */
@Configuration
class AdminBackendClientConfig {

  @Bean
  InternalApi adminBackendInternalApi(
      RestClient.Builder builder, @Value("${traveler.admin-backend.base-url}") String baseUrl) {
    // Short timeouts: the app gives up on a request after 3 seconds, and the catalogue falls
    // back to its last copy when the admin backend is slow.
    ClientHttpRequestFactory requestFactory =
        ClientHttpRequestFactoryBuilder.detect()
            .build(
                ClientHttpRequestFactorySettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(1))
                    .withReadTimeout(Duration.ofSeconds(2)));
    return new InternalApi(
        new ApiClient(builder.baseUrl(baseUrl).requestFactory(requestFactory).build()));
  }
}
