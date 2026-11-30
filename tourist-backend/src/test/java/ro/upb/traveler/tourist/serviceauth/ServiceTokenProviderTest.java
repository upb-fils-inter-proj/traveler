package ro.upb.traveler.tourist.serviceauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ServiceTokenProviderTest {

  private static final String TOKEN_URI = "http://authentik/application/o/token/";
  private static final ServiceClientProperties PROPERTIES =
      new ServiceClientProperties(TOKEN_URI, "traveler-tourist-backend", "s3cret value");

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
  private MockRestServiceServer authentik;
  private ServiceTokenProvider provider;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    authentik = MockRestServiceServer.bindTo(builder).build();
    provider = new ServiceTokenProvider(PROPERTIES, builder.build(), clock);
  }

  private static String answer(String token, long expiresIn) {
    return "{\"access_token\":\"%s\",\"token_type\":\"Bearer\",\"expires_in\":%d,\"scope\":\"\"}"
        .formatted(token, expiresIn);
  }

  private void expectTokenCall(String token, long expiresIn) {
    authentik
        .expect(once(), requestTo(TOKEN_URI))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Content-Type", "application/x-www-form-urlencoded"))
        .andExpect(
            content()
                .string(
                    "grant_type=client_credentials&client_id=traveler-tourist-backend"
                        + "&client_secret=s3cret+value"))
        .andRespond(withSuccess(answer(token, expiresIn), MediaType.APPLICATION_JSON));
  }

  @Test
  void asksForATokenWithTheClientCredentialsGrant() {
    expectTokenCall("t1", 300);

    assertThat(provider.token()).isEqualTo("t1");
    authentik.verify();
  }

  @Test
  void keepsTheTokenWhileItIsValid() {
    expectTokenCall("t1", 300);

    assertThat(provider.token()).isEqualTo("t1");
    clock.advance(Duration.ofSeconds(200));
    assertThat(provider.token()).isEqualTo("t1");

    authentik.verify();
  }

  @Test
  void asksForANewTokenThirtySecondsBeforeTheOldOneExpires() {
    expectTokenCall("t1", 300);
    expectTokenCall("t2", 300);

    assertThat(provider.token()).isEqualTo("t1");
    clock.advance(Duration.ofSeconds(269));
    assertThat(provider.token()).isEqualTo("t1");
    clock.advance(Duration.ofSeconds(1));
    assertThat(provider.token()).isEqualTo("t2");

    authentik.verify();
  }

  @Test
  void refreshReplacesTheRejectedTokenOnce() {
    expectTokenCall("t1", 300);
    expectTokenCall("t2", 300);

    String first = provider.token();
    String second = provider.refresh(first);

    assertThat(second).isEqualTo("t2");
    // A second caller that was refused the same token gets the new one without another call.
    assertThat(provider.refresh(first)).isEqualTo("t2");
    assertThat(provider.token()).isEqualTo("t2");
    authentik.verify();
  }

  @Test
  void failsWhenTheTokenEndpointIsDown() {
    authentik
        .expect(requestTo(TOKEN_URI))
        .andRespond(withException(new IOException("connection refused")));

    assertThatThrownBy(provider::token)
        .isInstanceOf(ServiceTokenException.class)
        .hasMessageContaining("did not give a token")
        .hasMessageNotContaining("s3cret");
  }

  @Test
  void failsWhenTheTokenEndpointAnswersAnError() {
    authentik.expect(requestTo(TOKEN_URI)).andRespond(withServerError());

    assertThatThrownBy(provider::token).isInstanceOf(ServiceTokenException.class);
  }

  @Test
  void failsWhenTheClientIsRefused() {
    authentik
        .expect(requestTo(TOKEN_URI))
        .andRespond(
            withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"invalid_client\"}"));

    assertThatThrownBy(provider::token).isInstanceOf(ServiceTokenException.class);
  }

  @Test
  void failsWhenTheAnswerHasNoToken() {
    authentik
        .expect(requestTo(TOKEN_URI))
        .andRespond(withSuccess("{\"expires_in\":300}", MediaType.APPLICATION_JSON));

    assertThatThrownBy(provider::token)
        .isInstanceOf(ServiceTokenException.class)
        .hasMessageContaining("without an access token");
  }

  @Test
  void aFailureIsNotCachedSoTheNextCallTriesAgain() {
    authentik.expect(once(), requestTo(TOKEN_URI)).andRespond(withServerError());
    expectTokenCall("t1", 300);

    assertThatThrownBy(provider::token).isInstanceOf(ServiceTokenException.class);
    assertThat(provider.token()).isEqualTo("t1");
  }

  @Test
  void isNotConfiguredWithoutASecret() {
    ServiceTokenProvider unconfigured =
        new ServiceTokenProvider(
            new ServiceClientProperties(TOKEN_URI, "traveler-tourist-backend", ""),
            RestClient.builder().build(),
            clock);

    assertThat(unconfigured.isConfigured()).isFalse();
    assertThatThrownBy(unconfigured::token).isInstanceOf(ServiceTokenException.class);
    assertThat(provider.isConfigured()).isTrue();
  }
}
