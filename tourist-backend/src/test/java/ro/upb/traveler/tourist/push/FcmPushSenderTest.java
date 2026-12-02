package ro.upb.traveler.tourist.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** FCM HTTP v1 requests against a fake HTTP server: nothing leaves the machine. */
class FcmPushSenderTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String DEVICE = "device-token-ABCDEFGH1234567890";

  /** What the fake server received. */
  record Seen(String method, String path, String authorization, String contentType, String body) {}

  private HttpServer server;
  private final List<Seen> seen = new CopyOnWriteArrayList<>();
  private final AtomicInteger sendStatus = new AtomicInteger(200);
  private volatile String sendBody = "{\"name\":\"projects/p/messages/1\"}";
  private KeyPair keys;
  private MutableClock clock;

  @BeforeEach
  void start() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    keys = generator.generateKeyPair();
    clock = new MutableClock(Instant.parse("2026-12-15T10:00:00Z"));
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          seen.add(
              new Seen(
                  exchange.getRequestMethod(),
                  exchange.getRequestURI().getPath(),
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  exchange.getRequestHeaders().getFirst("Content-Type"),
                  body));
          boolean token = exchange.getRequestURI().getPath().equals("/token");
          int status = token ? 200 : sendStatus.get();
          byte[] answer =
              (token ? "{\"access_token\":\"ya29.test\",\"expires_in\":3600}" : sendBody)
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  private String serviceAccount() {
    String pem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(keys.getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    return JSON.createObjectNode()
        .put("type", "service_account")
        .put("project_id", "traveler-test")
        .put("client_email", "push@traveler-test.iam.gserviceaccount.com")
        .put("private_key", pem)
        .put("token_uri", url() + "/token")
        .toString();
  }

  private FcmPushSender sender() {
    return FcmPushSender.create(serviceAccount(), url(), clock);
  }

  private static PushMessage message() {
    return new PushMessage(
        UUID.randomUUID(),
        "android",
        DEVICE,
        "Atenție: Peleș",
        "Drum închis din cauza unei alunecări de teren",
        Map.of("type", "danger", "attractionId", "6ba7b810-9dad-11d1-80b4-00c04fd430c8"));
  }

  @Test
  void sendsTheMessageToTheV1EndpointOfTheProjectWithABearerToken() throws Exception {
    sender().send(message());

    Seen send = seen.get(seen.size() - 1);
    assertThat(send.method()).isEqualTo("POST");
    assertThat(send.path()).isEqualTo("/v1/projects/traveler-test/messages:send");
    assertThat(send.authorization()).isEqualTo("Bearer ya29.test");
    assertThat(send.contentType()).startsWith("application/json");
    JsonNode m = JSON.readTree(send.body()).get("message");
    assertThat(m.get("token").asText()).isEqualTo(DEVICE);
    assertThat(m.at("/notification/title").asText()).isEqualTo("Atenție: Peleș");
    assertThat(m.at("/notification/body").asText())
        .isEqualTo("Drum închis din cauza unei alunecări de teren");
    assertThat(m.at("/data/type").asText()).isEqualTo("danger");
    assertThat(m.at("/data/attractionId").asText())
        .isEqualTo("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
    assertThat(m.at("/android/priority").asText()).isEqualTo("high");
    assertThat(m.at("/android/notification/channel_id").asText()).isEqualTo("safety_alerts");
    assertThat(m.at("/apns/headers/apns-priority").asText()).isEqualTo("10");
  }

  @Test
  void asksForTheAccessTokenWithASignedJwtOfTheServiceAccount() throws Exception {
    sender().send(message());

    Seen token = seen.get(0);
    assertThat(token.path()).isEqualTo("/token");
    assertThat(token.contentType()).isEqualTo("application/x-www-form-urlencoded");
    assertThat(token.body())
        .startsWith("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=");
    String jwt =
        java.net.URLDecoder.decode(
            token.body().substring(token.body().indexOf("assertion=") + 10),
            StandardCharsets.UTF_8);
    String[] parts = jwt.split("\\.");
    JsonNode header = JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
    JsonNode claims = JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
    assertThat(header.get("alg").asText()).isEqualTo("RS256");
    assertThat(claims.get("iss").asText()).isEqualTo("push@traveler-test.iam.gserviceaccount.com");
    assertThat(claims.get("scope").asText()).isEqualTo(FcmPushSender.SCOPE);
    assertThat(claims.get("aud").asText()).isEqualTo(url() + "/token");
    assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(3600);
    Signature check = Signature.getInstance("SHA256withRSA");
    check.initVerify((RSAPublicKey) keys.getPublic());
    check.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(check.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
  }

  @Test
  void theAccessTokenIsReusedUntilItIsAboutToExpire() throws Exception {
    FcmPushSender sender = sender();

    sender.send(message());
    sender.send(message());
    assertThat(seen.stream().filter(s -> s.path().equals("/token"))).hasSize(1);

    clock.advance(Duration.ofSeconds(3600 - 30));
    sender.send(message());
    assertThat(seen.stream().filter(s -> s.path().equals("/token"))).hasSize(2);
  }

  @Test
  void anUnregisteredTokenIsReportedAsInvalid() {
    sendStatus.set(404);
    sendBody =
        "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\",\"details\":"
            + "[{\"@type\":\"type.googleapis.com/google.firebase.fcm.v1.FcmError\","
            + "\"errorCode\":\"UNREGISTERED\"}]}}";

    assertThatThrownBy(() -> sender().send(message()))
        .isInstanceOfSatisfying(
            PushException.class,
            e -> {
              assertThat(e.tokenInvalid()).isTrue();
              assertThat(e.getMessage())
                  .contains("404")
                  .contains("UNREGISTERED")
                  .doesNotContain(DEVICE);
            });
  }

  @Test
  void aServerErrorIsAFailureButTheTokenStaysValid() {
    sendStatus.set(503);
    sendBody = "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}";

    assertThatThrownBy(() -> sender().send(message()))
        .isInstanceOfSatisfying(
            PushException.class,
            e -> {
              assertThat(e.tokenInvalid()).isFalse();
              assertThat(e.getMessage()).contains("503").contains("UNAVAILABLE");
            });
  }

  @Test
  void aFailureOfTheConnectionDoesNotLeakTheToken() {
    server.stop(0);

    assertThatThrownBy(() -> sender().send(message()))
        .isInstanceOf(PushException.class)
        .hasMessageNotContaining(DEVICE);
  }

  @Test
  void aKeyFileThatIsNotUsableFailsWithoutRepeatingItsContent() {
    assertThatThrownBy(
            () -> FcmPushSender.create("{\"project_id\":\"secret-project\"}", null, clock))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining("secret-project");
    assertThatThrownBy(() -> FcmPushSender.create("not json", null, clock))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theDefaultEndpointIsTheOneOfGoogle() {
    FcmPushSender sender = FcmPushSender.create(serviceAccount(), null, clock);

    assertThat(sender.sendUri().toString())
        .isEqualTo("https://fcm.googleapis.com/v1/projects/traveler-test/messages:send");
  }

  /** A clock that only moves when the test says so. */
  private static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant start) {
      this.now = start;
    }

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public ZoneId getZone() {
      return java.time.ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
