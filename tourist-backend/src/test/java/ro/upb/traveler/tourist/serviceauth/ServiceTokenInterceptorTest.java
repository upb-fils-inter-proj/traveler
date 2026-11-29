package ro.upb.traveler.tourist.serviceauth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

class ServiceTokenInterceptorTest {

  private static final String TOKEN_URI = "http://authentik/application/o/token/";
  private static final String TARGET = "http://admin-backend/internal/v1/status";

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
  private MockRestServiceServer authentik;
  private MockRestServiceServer target;
  private RestClient client;

  @BeforeEach
  void setUp() {
    RestClient.Builder tokenBuilder = RestClient.builder();
    authentik = MockRestServiceServer.bindTo(tokenBuilder).build();
    ServiceTokenProvider provider =
        new ServiceTokenProvider(
            new ServiceClientProperties(TOKEN_URI, "traveler-tourist-backend", "secret"),
            tokenBuilder.build(),
            clock);
    client = clientWith(provider);
  }

  private RestClient clientWith(ServiceTokenProvider provider) {
    RestClient.Builder builder =
        RestClient.builder().requestInterceptor(new ServiceTokenInterceptor(provider));
    target = MockRestServiceServer.bindTo(builder).build();
    return builder.build();
  }

  private void tokenIssued(String token) {
    authentik
        .expect(once(), requestTo(TOKEN_URI))
        .andRespond(
            withSuccess(
                "{\"access_token\":\"" + token + "\",\"expires_in\":300}",
                MediaType.APPLICATION_JSON));
  }

  @Test
  void addsTheBearerTokenToTheRequest() {
    tokenIssued("t1");
    target
        .expect(requestTo(TARGET))
        .andExpect(header("Authorization", "Bearer t1"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    client.get().uri(TARGET).retrieve().toBodilessEntity();

    authentik.verify();
    target.verify();
  }

  @Test
  void usesOneTokenForSeveralRequests() {
    tokenIssued("t1");
    target
        .expect(once(), requestTo(TARGET))
        .andExpect(header("Authorization", "Bearer t1"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
    target
        .expect(once(), requestTo(TARGET))
        .andExpect(header("Authorization", "Bearer t1"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    client.get().uri(TARGET).retrieve().toBodilessEntity();
    client.get().uri(TARGET).retrieve().toBodilessEntity();

    authentik.verify();
    target.verify();
  }

  @Test
  void aRefusedTokenIsReplacedAndTheRequestSentOnceMore() {
    tokenIssued("t1");
    tokenIssued("t2");
    target
        .expect(once(), requestTo(TARGET))
        .andExpect(header("Authorization", "Bearer t1"))
        .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    target
        .expect(once(), requestTo(TARGET))
        .andExpect(header("Authorization", "Bearer t2"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    client.get().uri(TARGET).retrieve().toBodilessEntity();

    authentik.verify();
    target.verify();
  }

  @Test
  void aSecond401GoesToTheCallerWithoutFurtherRetries() {
    tokenIssued("t1");
    tokenIssued("t2");
    target.expect(once(), requestTo(TARGET)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    target.expect(once(), requestTo(TARGET)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

    assertThatThrownBy(() -> client.get().uri(TARGET).retrieve().toBodilessEntity())
        .isInstanceOf(HttpClientErrorException.Unauthorized.class);

    authentik.verify();
    target.verify();
  }

  @Test
  void otherErrorsAreNotRetried() {
    tokenIssued("t1");
    target.expect(once(), requestTo(TARGET)).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.get().uri(TARGET).retrieve().toBodilessEntity())
        .isInstanceOf(HttpClientErrorException.Forbidden.class);

    target.verify();
  }

  @Test
  void withoutServiceClientSettingsTheRequestGoesOutWithoutToken() {
    RestClient plain =
        clientWith(
            new ServiceTokenProvider(
                new ServiceClientProperties("", "", ""), RestClient.builder().build(), clock));
    target
        .expect(requestTo(TARGET))
        .andExpect(headerDoesNotExist("Authorization"))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    plain.get().uri(TARGET).retrieve().toBodilessEntity();

    target.verify();
  }

  @Test
  void aDownTokenEndpointFailsTheCallInsteadOfSendingItWithoutToken() {
    authentik.expect(requestTo(TOKEN_URI)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

    assertThatThrownBy(() -> client.get().uri(TARGET).retrieve().toBodilessEntity())
        .isInstanceOf(ServiceTokenException.class);
  }
}
