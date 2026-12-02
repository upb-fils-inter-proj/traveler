package ro.upb.traveler.tourist.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.resilience.Breakers;

class TwilioVerifyClientTest {

  private static final String PHONE = "+40721234567";
  private static final String BASE = "https://verify.test";
  private static final String VERIFICATIONS = BASE + "/v2/Services/VA123/Verifications";
  private static final String CHECK = BASE + "/v2/Services/VA123/VerificationCheck";
  private static final SmsProperties.Twilio SETTINGS =
      new SmsProperties.Twilio("AC1", "SK1", "key secret", "VA123", BASE);
  private static final String BASIC =
      "Basic " + Base64.getEncoder().encodeToString("SK1:key secret".getBytes());

  private MockRestServiceServer twilio;
  private SmsVerificationClient client;
  private ResilientSmsVerificationClient resilient;
  private CircuitBreaker breaker;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder();
    twilio = MockRestServiceServer.bindTo(builder).build();
    client = SmsConfig.twilio(SETTINGS, builder);
    breaker =
        CircuitBreaker.of(
            Breakers.SMS_PROVIDER,
            CircuitBreakerConfig.custom().slidingWindowSize(10).minimumNumberOfCalls(10).build());
    resilient = new ResilientSmsVerificationClient(client, breaker, Duration.ofSeconds(2));
  }

  @AfterEach
  void stop() {
    resilient.destroy();
  }

  private void answerCheck(HttpStatus status, String json) {
    twilio
        .expect(requestTo(CHECK))
        .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(json));
  }

  private void answerSend(HttpStatus status, String json) {
    twilio
        .expect(requestTo(VERIFICATIONS))
        .andRespond(withStatus(status).contentType(MediaType.APPLICATION_JSON).body(json));
  }

  private static String error(int code, String message, int status) {
    return "{\"code\":%d,\"message\":\"%s\",\"status\":%d}".formatted(code, message, status);
  }

  @Test
  void sendPostsToAndChannelSmsWithBasicAuth() {
    twilio
        .expect(requestTo(VERIFICATIONS))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", BASIC))
        .andExpect(header("Content-Type", "application/x-www-form-urlencoded"))
        .andExpect(content().string("To=%2B40721234567&Channel=sms"))
        .andRespond(withSuccess("{\"status\":\"pending\"}", MediaType.APPLICATION_JSON));

    client.sendCode(PHONE);

    twilio.verify();
  }

  @Test
  void checkPostsToAndCodeWithBasicAuth() {
    twilio
        .expect(requestTo(CHECK))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", BASIC))
        .andExpect(content().string("To=%2B40721234567&Code=123456"))
        .andRespond(withSuccess("{\"status\":\"approved\"}", MediaType.APPLICATION_JSON));

    assertThat(client.checkCode(PHONE, " 123456 ")).isEqualTo(VerificationResult.VALID);
    twilio.verify();
  }

  @Test
  void checkStatusesMapToResults() {
    String[][] cases = {
      {"approved", "VALID"},
      {"pending", "INVALID"},
      {"max_attempts_reached", "TOO_MANY_ATTEMPTS"},
      {"expired", "EXPIRED"},
      {"canceled", "EXPIRED"},
    };
    for (String[] c : cases) {
      answerCheck(HttpStatus.OK, "{\"status\":\"" + c[0] + "\"}");
    }
    for (String[] c : cases) {
      assertThat(client.checkCode(PHONE, "123456")).hasToString(c[1]);
    }
  }

  @Test
  void anUnknownCheckStatusIsAFailure() {
    answerCheck(HttpStatus.OK, "{\"status\":\"surprise\"}");
    assertThatThrownBy(() -> client.checkCode(PHONE, "123456"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void checkWithoutAPendingVerificationIsExpired() {
    answerCheck(HttpStatus.NOT_FOUND, error(20404, "not found", 404));
    assertThat(client.checkCode(PHONE, "123456")).isEqualTo(VerificationResult.EXPIRED);
  }

  @Test
  void tooManyChecksAreTooManyAttempts() {
    answerCheck(HttpStatus.TOO_MANY_REQUESTS, error(60202, "Max check attempts reached", 429));
    answerCheck(HttpStatus.TOO_MANY_REQUESTS, "");
    assertThat(client.checkCode(PHONE, "123456")).isEqualTo(VerificationResult.TOO_MANY_ATTEMPTS);
    assertThat(client.checkCode(PHONE, "123456")).isEqualTo(VerificationResult.TOO_MANY_ATTEMPTS);
  }

  @Test
  void aCodeOfTheWrongShapeIsAWrongCode() {
    answerCheck(HttpStatus.BAD_REQUEST, error(60200, "Invalid parameter: Code", 400));
    assertThat(client.checkCode(PHONE, "12")).isEqualTo(VerificationResult.INVALID);
  }

  @Test
  void tooManySendsAreRejectedNotFailed() {
    answerSend(HttpStatus.TOO_MANY_REQUESTS, error(60203, "Max send attempts reached", 429));
    assertThatThrownBy(() -> client.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.TooManyRequests.class);
  }

  @Test
  void anInvalidNumberIsRejected() {
    answerSend(HttpStatus.BAD_REQUEST, error(60200, "Invalid parameter `To`: +4", 400));
    answerSend(HttpStatus.FORBIDDEN, error(60205, "SMS is not supported by landline", 403));
    assertThatThrownBy(() -> client.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.InvalidPhone.class);
    assertThatThrownBy(() -> client.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.InvalidPhone.class);
  }

  @Test
  void numbersTwilioCannotReachAreRejectedNotFailed() {
    answerSend(HttpStatus.BAD_REQUEST, error(21608, "Unverified number, trial account", 400));
    answerSend(HttpStatus.FORBIDDEN, error(60410, "Delivery attempt blocked", 403));
    answerSend(HttpStatus.FORBIDDEN, error(60605, "Geo permissions", 403));
    answerSend(HttpStatus.BAD_REQUEST, error(12345, "Something new", 400));
    answerSend(HttpStatus.BAD_REQUEST, error(21211, "Invalid 'To'", 400));
    answerSend(HttpStatus.BAD_REQUEST, error(21614, "Not a mobile number", 400));
    for (int i = 0; i < 4; i++) {
      assertThatThrownBy(() -> resilient.sendCode(PHONE))
          .isInstanceOf(SmsRejectedException.NotReachable.class);
    }
    assertThatThrownBy(() -> resilient.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.InvalidPhone.class);
    assertThatThrownBy(() -> resilient.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.InvalidPhone.class);
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
  }

  @Test
  void badCredentialsAreFailures() {
    answerSend(HttpStatus.UNAUTHORIZED, error(20003, "Authenticate", 401));
    answerSend(HttpStatus.FORBIDDEN, error(20403, "Permission denied", 403));
    answerSend(HttpStatus.NOT_FOUND, error(20404, "Service not found", 404));
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> resilient.sendCode(PHONE))
          .isInstanceOf(SmsUnavailableException.class);
    }
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(3);
  }

  @Test
  void serverErrorsAndConnectionErrorsAreFailures() {
    answerSend(HttpStatus.INTERNAL_SERVER_ERROR, "{}");
    answerSend(HttpStatus.UNAUTHORIZED, error(20003, "Authenticate", 401));
    twilio.expect(requestTo(VERIFICATIONS)).andRespond(withException(new IOException("reset")));
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> client.sendCode(PHONE)).isInstanceOf(RuntimeException.class);
    }
  }

  @Test
  void theBreakerCountsOnlyRealFailures() {
    // Four answers that are not failures ...
    answerCheck(HttpStatus.OK, "{\"status\":\"pending\"}");
    answerCheck(HttpStatus.NOT_FOUND, "{}");
    answerCheck(HttpStatus.TOO_MANY_REQUESTS, error(60202, "max", 429));
    answerSend(HttpStatus.BAD_REQUEST, error(60200, "Invalid parameter `To`", 400));
    answerSend(HttpStatus.TOO_MANY_REQUESTS, error(60203, "max", 429));
    answerSend(HttpStatus.BAD_GATEWAY, "{}");
    twilio.expect(requestTo(VERIFICATIONS)).andRespond(withException(new IOException("down")));
    resilient.checkCode(PHONE, "1");
    resilient.checkCode(PHONE, "2");
    resilient.checkCode(PHONE, "3");
    assertThatThrownBy(() -> resilient.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.InvalidPhone.class);
    assertThatThrownBy(() -> resilient.sendCode(PHONE))
        .isInstanceOf(SmsRejectedException.TooManyRequests.class);
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
    assertThat(breaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(5);

    // ... then a 502 and a connection error are failures, shown as unavailable.
    assertThatThrownBy(() -> resilient.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);
    assertThatThrownBy(() -> resilient.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(2);
  }

  @Test
  void aSlowAnswerTimesOut() {
    ResilientSmsVerificationClient fast =
        new ResilientSmsVerificationClient(
            new SmsVerificationClient() {
              @Override
              public void sendCode(String phoneE164) {
                sleep();
              }

              @Override
              public VerificationResult checkCode(String phoneE164, String code) {
                return VerificationResult.VALID;
              }
            },
            breaker,
            Duration.ofMillis(100));
    assertThatThrownBy(() -> fast.sendCode(PHONE)).isInstanceOf(SmsUnavailableException.class);
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    fast.destroy();
  }

  private static void sleep() {
    try {
      Thread.sleep(2000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
