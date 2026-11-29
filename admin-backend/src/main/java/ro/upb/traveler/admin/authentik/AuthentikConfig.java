package ro.upb.traveler.admin.authentik;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(AuthentikProperties.class)
class AuthentikConfig {

  static final Duration TIMEOUT = Duration.ofSeconds(5);

  @Bean
  AuthentikClient authentikClient(AuthentikProperties properties) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .version(HttpClient.Version.HTTP_1_1)
                .build());
    requests.setReadTimeout(TIMEOUT);
    return new HttpAuthentikClient(
        restClientBuilder(properties).requestFactory(requests).build(), properties);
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
