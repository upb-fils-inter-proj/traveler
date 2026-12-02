package ro.upb.traveler.tourist.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * SMS codes with Twilio Verify (v2 REST API). Twilio creates, stores and checks the code, so
 * nothing is kept here and no {@link OtpStore} is used. The HTTP client given to it must have the
 * base URL, the Basic auth (API key SID and secret) and the timeouts.
 *
 * <p>How answers map (only provider failures may reach the circuit breaker as exceptions):
 *
 * <ul>
 *   <li>check, status {@code approved}: VALID; {@code pending}: INVALID; {@code
 *       max_attempts_reached}: TOO_MANY_ATTEMPTS; {@code expired}, {@code canceled}, {@code
 *       deleted}: EXPIRED
 *   <li>check, HTTP 404 (verification expired, used, or never sent): EXPIRED
 *   <li>HTTP 429 or error 60202 on check: TOO_MANY_ATTEMPTS
 *   <li>HTTP 429 or error 60203 on send: {@link SmsRejectedException.TooManyRequests}
 *   <li>HTTP 400 error 60200 about {@code To}, errors 21211 and 21614, or 403 error 60205
 *       (landline): {@link SmsRejectedException.InvalidPhone}
 *   <li>on send, any other 4xx except 401, 404 and permission 403s (21608 trial account and
 *       unverified number, 60410 and 60605 blocked destination, unknown 400): {@link
 *       SmsRejectedException.NotReachable}
 *   <li>HTTP 400 error 60200 about {@code Code} (not 4 to 10 characters): INVALID
 *   <li>timeouts, connection errors, 5xx, and anything else (wrong credentials, wrong service): an
 *       exception, which counts as a failure
 * </ul>
 */
public class TwilioVerifyClient implements SmsVerificationClient {

  static final int INVALID_PARAMETER = 60200;
  static final int MAX_CHECK_ATTEMPTS = 60202;
  static final int MAX_SEND_ATTEMPTS = 60203;
  static final int LANDLINE = 60205;
  static final int INVALID_TO = 21211;
  static final int NOT_MOBILE = 21614;
  static final int TRIAL_UNVERIFIED = 21608;
  static final int DELIVERY_BLOCKED = 60410;
  static final int GEO_PERMISSION = 60605;

  private static final Logger log = LoggerFactory.getLogger(TwilioVerifyClient.class);
  private static final ObjectMapper JSON = new ObjectMapper();

  private final RestClient http;
  private final String serviceSid;

  public TwilioVerifyClient(RestClient http, String serviceSid) {
    this.http = http;
    this.serviceSid = serviceSid;
  }

  @Override
  public void sendCode(String phoneE164) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("To", phoneE164);
    form.add("Channel", "sms");
    Answer answer = post("Verifications", form);
    if (answer.ok()) {
      log.info("Twilio Verify code requested for {}", PhoneNumbers.mask(phoneE164));
      return;
    }
    if (answer.status() == 429 || answer.errorCode() == MAX_SEND_ATTEMPTS) {
      throw new SmsRejectedException.TooManyRequests("Twilio: too many codes for this number");
    }
    if (isInvalidPhone(answer)) {
      throw new SmsRejectedException.InvalidPhone("Twilio does not accept this phone number");
    }
    if (isNumberProblem(answer)) {
      throw new SmsRejectedException.NotReachable(
          "Twilio cannot send to this number (error " + answer.errorCode() + ")");
    }
    throw failure("send", answer);
  }

  @Override
  public VerificationResult checkCode(String phoneE164, String code) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("To", phoneE164);
    form.add("Code", code == null ? "" : code.strip());
    Answer answer = post("VerificationCheck", form);
    if (answer.ok()) {
      return switch (answer.body().path("status").asText("")) {
        case "approved" -> VerificationResult.VALID;
        case "pending", "failed" -> VerificationResult.INVALID;
        case "max_attempts_reached" -> VerificationResult.TOO_MANY_ATTEMPTS;
        case "expired", "canceled", "deleted" -> VerificationResult.EXPIRED;
        default -> throw failure("check", answer);
      };
    }
    if (answer.status() == 404) {
      return VerificationResult.EXPIRED;
    }
    if (answer.status() == 429 || answer.errorCode() == MAX_CHECK_ATTEMPTS) {
      return VerificationResult.TOO_MANY_ATTEMPTS;
    }
    if (isInvalidPhone(answer)) {
      throw new SmsRejectedException.InvalidPhone("Twilio does not accept this phone number");
    }
    if (answer.status() == 400 && answer.errorCode() == INVALID_PARAMETER) {
      // The Code parameter is not 4 to 10 characters: a wrong code.
      return VerificationResult.INVALID;
    }
    throw failure("check", answer);
  }

  private static boolean isInvalidPhone(Answer answer) {
    if (answer.status() == 403 && answer.errorCode() == LANDLINE) {
      return true;
    }
    if (answer.errorCode() == INVALID_TO || answer.errorCode() == NOT_MOBILE) {
      return true;
    }
    return answer.status() == 400
        && answer.errorCode() == INVALID_PARAMETER
        && answer.body().path("message").asText("").contains("To");
  }

  /**
   * On send, any other 4xx is about the request (this number), not about Twilio or our setup: a
   * trial account and an unverified number (21608), a blocked destination (60410 fraud guard, 60605
   * geo permission), or an error we do not know. Not counted for the breaker, or a few tries with
   * such numbers would switch the profile feature off. Not these: 401 (bad key), 404 (no such
   * service) and the permission errors of 403 (20403, or a 403 without a code), which mean our
   * configuration is wrong and must count.
   */
  private static boolean isNumberProblem(Answer answer) {
    int status = answer.status();
    if (status < 400 || status >= 500 || status == 401 || status == 404) {
      return false;
    }
    if (status == 403) {
      return answer.errorCode() == TRIAL_UNVERIFIED
          || answer.errorCode() == DELIVERY_BLOCKED
          || answer.errorCode() == GEO_PERMISSION;
    }
    return true;
  }

  private Answer post(String resource, MultiValueMap<String, String> form) {
    return http.post()
        .uri("/v2/Services/{service}/{resource}", serviceSid, resource)
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(form)
        .exchange((request, response) -> {
          int status = response.getStatusCode().value();
          JsonNode body;
          try {
            body = JSON.readTree(response.getBody());
          } catch (IOException e) {
            body = null;
          }
          return new Answer(status, body == null ? JSON.nullNode() : body);
        });
  }

  private static IllegalStateException failure(String action, Answer answer) {
    // Only the status and Twilio's error code: never the request, so no number and no code.
    return new IllegalStateException(
        "Twilio Verify "
            + action
            + " failed: HTTP "
            + answer.status()
            + ", error "
            + answer.errorCode());
  }

  private record Answer(int status, JsonNode body) {
    boolean ok() {
      return status >= 200 && status < 300;
    }

    int errorCode() {
      return body.path("code").asInt(0);
    }
  }
}
