package ro.upb.traveler.admin.authentik;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.admin.resilience.Breakers;
import ro.upb.traveler.admin.resilience.CircuitBreakerInterceptor;

@Configuration
@EnableConfigurationProperties(AuthentikProperties.class)
class AuthentikConfig {

  static final Duration TIMEOUT = Duration.ofSeconds(5);

  @Bean
  AuthentikClient authentikClient(AuthentikProperties properties, CircuitBreakerRegistry breakers) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .version(HttpClient.Version.HTTP_1_1)
                .build());
    requests.setReadTimeout(TIMEOUT);
    // Every call has a timeout and goes through the "authentik" circuit breaker.
    return new HttpAuthentikClient(
        restClientBuilder(properties)
            .requestFactory(requests)
            .requestInterceptor(
                new CircuitBreakerInterceptor(breakers.circuitBreaker(Breakers.AUTHENTIK)))
            .build(),
        properties);
  }

  /** Base URL, token and JSON headers; the request factory is added by the caller. */
  static RestClient.Builder restClientBuilder(AuthentikProperties properties) {
    RestClient.Builder builder =
        RestClient.builder().defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
    if (properties.configured()) {
      builder
          .baseUrl(properties.apiUrl().replaceAll("/+$", ""))
          .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiToken());
    }
    return builder;
  }
}
