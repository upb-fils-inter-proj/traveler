package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenInterceptor;
import ro.upb.traveler.tourist.serviceauth.ServiceTokenProvider;

class AdminIdentityEraserTest {

  private static final String SUBJECT = "6f1c2b1e-0000-4000-8000-000000000001";
  private static final String URL = "http://admin-backend/internal/v1/identities/" + SUBJECT;

  private final RestClient.Builder builder = RestClient.builder();
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
  private final IdentityEraser eraser;
  private final ServiceTokenProvider tokens;

  AdminIdentityEraserTest() {
    tokens = org.mockito.Mockito.mock(ServiceTokenProvider.class);
    org.mockito.Mockito.when(tokens.isConfigured()).thenReturn(true);
    org.mockito.Mockito.when(tokens.token()).thenReturn("service-token");
    eraser =
        new AdminIdentityEraser(
            builder
                .baseUrl("http://admin-backend")
                .requestInterceptor(new ServiceTokenInterceptor(tokens))
                .build());
  }

  @Test
  void deletesTheIdentityWithTheServiceToken() {
    server
        .expect(requestTo(URL))
        .andExpect(method(HttpMethod.DELETE))
        .andExpect(header("Authorization", "Bearer service-token"))
        .andRespond(withNoContent());

    assertThat(eraser.delete(SUBJECT)).isEqualTo(IdentityEraser.Result.DELETED);
    server.verify();
  }

  @Test
  void aStaffOrProtectedUserIsRefusedForGood() {
    server
        .expect(requestTo(URL))
        .andRespond(
            withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body("{\"status\":409,\"code\":\"STAFF_ACCOUNT\"}"));

    assertThat(eraser.delete(SUBJECT)).isEqualTo(IdentityEraser.Result.REFUSED);
  }

  @Test
  void aSubjectThatIsNotAUuidIsRefusedWithoutACall() {
    assertThat(eraser.delete("tourist-123")).isEqualTo(IdentityEraser.Result.REFUSED);
    server.verify();
  }

  @Test
  void anUnavailableAdminBackendIsAFailureToRetry() {
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
    assertThatThrownBy(() -> eraser.delete(SUBJECT)).isInstanceOf(RestClientException.class);

    server.reset();
    server.expect(requestTo(URL)).andRespond(withServerError());
    assertThatThrownBy(() -> eraser.delete(SUBJECT)).isInstanceOf(RestClientException.class);
  }

  @Test
  void aRefusedServiceTokenIsAFailureToRetryNotADrop() {
    org.mockito.Mockito.when(tokens.refresh("service-token")).thenReturn("new-token");
    // The interceptor fetches a new token once and sends the request again.
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

    assertThatThrownBy(() -> eraser.delete(SUBJECT)).isInstanceOf(RestClientException.class);
  }
}
