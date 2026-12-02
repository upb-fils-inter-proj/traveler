package ro.upb.traveler.tourist.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

/**
 * Sends pushes with the Firebase Cloud Messaging HTTP v1 API ({@code POST
 * /v1/projects/{project}/messages:send}); FCM reaches iOS devices through APNs. Authentication is
 * the OAuth 2.0 flow of a Google service account: a JWT signed with the private key of the key file
 * is exchanged at its {@code token_uri} for an access token (scope {@code firebase.messaging}),
 * which is kept until a minute before it expires. It needs nothing but the JDK and Jackson.
 *
 * <p>The message has a {@code notification} (title and body, so the system shows it even when the
 * app is in the background or the phone is locked), the {@code data} of the app and high priority
 * on Android (in the {@code safety_alerts} channel of the app) and in APNs. Selected with {@code
 * traveler.push.provider=fcm}; not used without credentials (see {@link PushConfig}). Neither the
 * key nor the device tokens are ever logged.
 */
public class FcmPushSender implements PushSender {

  /** The notification channel of the Android app ("Safety alerts"), created by the app at start. */
  static final String ANDROID_CHANNEL_ID = "safety_alerts";

  static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
  static final String DEFAULT_BASE_URL = "https://fcm.googleapis.com";
  static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final ObjectMapper JSON = new ObjectMapper();

  private final String projectId;
  private final String clientEmail;
  private final PrivateKey privateKey;
  private final URI tokenUri;
  private final String baseUrl;
  private final Clock clock;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

  private String accessToken;
  private Instant accessTokenExpires = Instant.MIN;

  FcmPushSender(
      String projectId,
      String clientEmail,
      PrivateKey privateKey,
      URI tokenUri,
      String baseUrl,
      Clock clock) {
    this.projectId = projectId;
    this.clientEmail = clientEmail;
    this.privateKey = privateKey;
    this.tokenUri = tokenUri;
    this.baseUrl = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl;
    this.clock = clock;
  }

  /**
   * Reads the key file of a service account ({@code project_id}, {@code client_email}, {@code
   * private_key}, optional {@code token_uri}).
   *
   * @throws IllegalStateException when the JSON is not usable; the message never holds its content
   */
  static FcmPushSender create(String serviceAccountJson, String baseUrl, Clock clock) {
    try {
      JsonNode key = JSON.readTree(serviceAccountJson);
      String project = text(key, "project_id");
      String email = text(key, "client_email");
      PrivateKey privateKey = privateKey(text(key, "private_key"));
      String tokenUri = key.hasNonNull("token_uri") ? key.get("token_uri").asText() : null;
      return new FcmPushSender(
          project,
          email,
          privateKey,
          URI.create(tokenUri == null || tokenUri.isBlank() ? DEFAULT_TOKEN_URI : tokenUri),
          baseUrl,
          clock);
    } catch (JsonProcessingException | GeneralSecurityException | IllegalArgumentException e) {
      throw new IllegalStateException(
          "TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON is not a usable service account key file ("
              + e.getClass().getSimpleName()
              + ")");
    }
  }

  private static String text(JsonNode node, String field) {
    if (!node.hasNonNull(field) || node.get(field).asText().isBlank()) {
      throw new IllegalArgumentException("missing " + field);
    }
    return node.get(field).asText();
  }

  private static PrivateKey privateKey(String pem) throws GeneralSecurityException {
    String base64 =
        pem.replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .replaceAll("\\s", "");
    return KeyFactory.getInstance("RSA")
        .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
  }

  @Override
  public void send(PushMessage message) throws PushException {
    String body = requestBody(message);
    HttpResponse<String> response = post(sendUri(), body, "application/json; UTF-8", bearer());
    int status = response.statusCode();
    if (status == 401 || status == 403) {
      forgetAccessToken();
    }
    if (status / 100 == 2) {
      return;
    }
    throw new PushException(
        "FCM answered " + status + " " + errorCode(response.body()),
        status == 404 || "UNREGISTERED".equals(errorCode(response.body())),
        null);
  }

  /** The URI of the send operation of this project. */
  URI sendUri() {
    return URI.create(baseUrl + "/v1/projects/" + projectId + "/messages:send");
  }

  /** The JSON body of the send operation for this message. */
  String requestBody(PushMessage message) {
    ObjectNode root = JSON.createObjectNode();
    ObjectNode m = root.putObject("message");
    m.put("token", message.token());
    ObjectNode notification = m.putObject("notification");
    notification.put("title", message.title());
    notification.put("body", message.body());
    ObjectNode data = m.putObject("data");
    for (Map.Entry<String, String> e : message.data().entrySet()) {
      data.put(e.getKey(), e.getValue());
    }
    ObjectNode android = m.putObject("android");
    android.put("priority", "high");
    android.putObject("notification").put("channel_id", ANDROID_CHANNEL_ID);
    ObjectNode apns = m.putObject("apns");
    apns.putObject("headers").put("apns-priority", "10");
    apns.putObject("payload").putObject("aps").put("sound", "default");
    return root.toString();
  }

  private synchronized String bearer() throws PushException {
    Instant now = clock.instant();
    if (accessToken != null && now.isBefore(accessTokenExpires.minusSeconds(60))) {
      return accessToken;
    }
    String form =
        "grant_type="
            + URLEncoder.encode(
                "urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
            + "&assertion="
            + URLEncoder.encode(assertion(now), StandardCharsets.UTF_8);
    HttpResponse<String> response = post(tokenUri, form, "application/x-www-form-urlencoded", null);
    if (response.statusCode() / 100 != 2) {
      throw new PushException("The Google token endpoint answered " + response.statusCode());
    }
    try {
      JsonNode answer = JSON.readTree(response.body());
      accessToken = answer.get("access_token").asText();
      accessTokenExpires = now.plusSeconds(answer.path("expires_in").asLong(3600));
      return accessToken;
    } catch (JsonProcessingException | NullPointerException e) {
      throw new PushException("The Google token endpoint answered with something unexpected");
    }
  }

  private synchronized void forgetAccessToken() {
    accessToken = null;
  }

  /** The signed JWT (RS256) that asks for an access token. */
  String assertion(Instant now) throws PushException {
    try {
      ObjectNode header = JSON.createObjectNode();
      header.put("alg", "RS256");
      header.put("typ", "JWT");
      ObjectNode claims = JSON.createObjectNode();
      claims.put("iss", clientEmail);
      claims.put("scope", SCOPE);
      claims.put("aud", tokenUri.toString());
      claims.put("iat", now.getEpochSecond());
      claims.put("exp", now.plusSeconds(3600).getEpochSecond());
      String signingInput = b64(header.toString()) + "." + b64(claims.toString());
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(privateKey);
      signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return signingInput
          + "."
          + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new PushException("The service account key cannot sign", e);
    }
  }

  private static String b64(String json) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  private HttpResponse<String> post(URI uri, String body, String contentType, String bearer)
      throws PushException {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(uri)
            .timeout(TIMEOUT)
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (bearer != null) {
      request.header("Authorization", "Bearer " + bearer);
    }
    try {
      return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new PushException(
          "The request to " + uri.getHost() + " failed: " + e.getClass().getSimpleName());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new PushException("The request to " + uri.getHost() + " was interrupted");
    }
  }

  /** The {@code errorCode} of the FCM error details, or the status text, or an empty string. */
  private static String errorCode(String body) {
    try {
      JsonNode error = JSON.readTree(body).path("error");
      for (JsonNode detail : error.path("details")) {
        if (detail.hasNonNull("errorCode")) {
          return detail.get("errorCode").asText();
        }
      }
      return error.path("status").asText("");
    } catch (JsonProcessingException | RuntimeException e) {
      return "";
    }
  }
}
