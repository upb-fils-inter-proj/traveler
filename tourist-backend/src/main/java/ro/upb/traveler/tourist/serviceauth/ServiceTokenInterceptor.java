package ro.upb.traveler.tourist.serviceauth;

import java.io.IOException;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Adds {@code Authorization: Bearer} with a service token to every request. When the other backend
 * answers 401, it gets a new token and sends the request once more; a second 401 goes to the
 * caller. When the service client is not configured the request goes out as it is.
 */
public class ServiceTokenInterceptor implements ClientHttpRequestInterceptor {

  private final ServiceTokenProvider tokens;

  public ServiceTokenInterceptor(ServiceTokenProvider tokens) {
    this.tokens = tokens;
  }

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    if (!tokens.isConfigured()) {
      return execution.execute(request, body);
    }
    String token = tokens.token();
    request.getHeaders().setBearerAuth(token);
    ClientHttpResponse response = execution.execute(request, body);
    if (response.getStatusCode().value() != HttpStatus.UNAUTHORIZED.value()) {
      return response;
    }
    response.close();
    request.getHeaders().setBearerAuth(tokens.refresh(token));
    return execution.execute(request, body);
  }
}
