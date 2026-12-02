package ro.upb.traveler.admin.serviceauth;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** The service token of this backend for its calls to the tourist backend. */
@Configuration
@EnableConfigurationProperties(ServiceClientProperties.class)
public class ServiceClientConfig {

  /** Longest wait for the token endpoint, to connect and to answer. */
  static final Duration TOKEN_TIMEOUT = Duration.ofSeconds(2);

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

  /** Gets the token at start-up and renews it before it expires (see the class). */
  @Bean(initMethod = "start", destroyMethod = "stop")
  ServiceTokenRenewer serviceTokenRenewer(ServiceTokenProvider tokens) {
    return new ServiceTokenRenewer(
        tokens,
        Executors.newSingleThreadScheduledExecutor(runnable -> {
          Thread thread = new Thread(runnable, "service-token-renewer");
          thread.setDaemon(true);
          return thread;
        }));
  }

  @Bean
  ServiceTokenInterceptor serviceTokenInterceptor(ServiceTokenProvider tokens) {
    return new ServiceTokenInterceptor(tokens);
  }
}
