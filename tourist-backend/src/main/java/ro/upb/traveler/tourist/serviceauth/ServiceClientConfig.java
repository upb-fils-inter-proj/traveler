package ro.upb.traveler.tourist.serviceauth;

import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** The service token of this backend for its calls to the admin backend. */
@Configuration
@EnableConfigurationProperties(ServiceClientProperties.class)
public class ServiceClientConfig {

  /** Longest wait for the token endpoint, to connect and to answer. */
  static final Duration TOKEN_TIMEOUT = Duration.ofMillis(500);

  @Bean
  ServiceTokenProvider serviceTokenProvider(ServiceClientProperties properties) {
    RestClient http =
        RestClient.builder()
            .requestFactory(
                ClientHttpRequestFactoryBuilder.detect()
                    .build(
                        ClientHttpRequestFactorySettings.defaults()
                            .withConnectTimeout(TOKEN_TIMEOUT)
                            .withReadTimeout(TOKEN_TIMEOUT)))
            .build();
    return new ServiceTokenProvider(properties, http, Clock.systemUTC());
  }

  @Bean
  ServiceTokenInterceptor serviceTokenInterceptor(ServiceTokenProvider tokens) {
    return new ServiceTokenInterceptor(tokens);
  }
}
