package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.report.ValidationReport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.TestTokens;
import ro.upb.traveler.tourist.outbox.OutboxSender;

/**
 * The outbox sender on PostgreSQL with a fake admin backend: a claim becomes an outbox row, the
 * sender delivers it and marks it sent; a failure keeps the rows unsent; a batch sent again after a
 * lost answer is counted once by a fake that keeps the event ids like the real inbox. It lives in
 * this package to reuse the claim fixtures of ClaimsIT. The scheduler is off: the tests call the
 * job directly.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OutboxSenderIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final FakeAdmin ADMIN = new FakeAdmin();
  private static final KeyPair QR_KEYS = QrTokens.newKeyPair();
  private static final ObjectMapper JSON = new ObjectMapper();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("traveler.admin-backend.base-url", ADMIN::url);
    // The tests make the admin backend fail on purpose; the circuit breaker has its own tests.
    registry.add(
        "resilience4j.circuitbreaker.instances.adminBackend.minimumNumberOfCalls", () -> "100000");
    registry.add("traveler.attractions.retry-backoff", () -> "0s");
    registry.add("traveler.scheduling.enabled", () -> "false");
    // No waiting after a failure, so a test can retry at once.
    registry.add("traveler.outbox.backoff", () -> "0s");
    registry.add("traveler.outbox.max-backoff", () -> "0s");
    registry.add(
        "traveler.qr.public-key",
        () -> Base64.getEncoder().encodeToString(QR_KEYS.getPublic().getEncoded()));
  }

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  @AfterAll
  static void stopFake() {
    ADMIN.close();
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;
  @Autowired private OutboxSender sender;
  @Autowired private TransactionTemplate transaction;

  private final UUID peles = UUID.randomUUID();

  @BeforeEach
  void setUp() throws Exception {
    jdbc.update("delete from outbox_events");
    ADMIN.reset();
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
    String catalogue =
        JSON.writeValueAsString(
            Fixtures.changes(
                7, Fixtures.open(peles, Fixtures.PELES_LAT, Fixtures.PELES_LON, "Peleș", "Peles")));
    ADMIN.catalogue(catalogue);
  }

  private UUID signUpAndClaimPeles() throws Exception {
    String subject = "tourist-" + UUID.randomUUID();
    String bearer = "Bearer " + TOKENS.token(subject);
    UUID userId =
        UUID.fromString(
            JsonPath.read(
                mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andReturn()
                    .getResponse()
                    .getContentAsString(),
                "$.userId"));
    jdbc.update("update app_users set status = 'active' where id = ?", userId);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at)
        values (?, 'Ana', 'Pop', '+40' || floor(random() * 1000000000)::bigint, now(), now())
        """,
        userId);
    redis.delete(redis.keys("user-*"));
    String body =
        JSON.writeValueAsString(
            Map.of(
                "qrToken",
                QrTokens.sign(QR_KEYS.getPrivate(), peles, 1),
                "lat",
                Fixtures.PELES_LAT,
                "lon",
                Fixtures.PELES_LON,
                "accuracyM",
                5));
    mvc.perform(
            post("/claims")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());
    return userId;
  }

  private void insertClaims(int count) {
    jdbc.update(
        """
        insert into outbox_events (type, payload)
        select 'claim', jsonb_build_object('attractionId', cast(? as text), 'points', 10,
                                           'claimedAt', '2026-11-29T10:00:00Z')
        from generate_series(1, ?)
        """,
        peles.toString(),
        count);
  }

  private int unsent() {
    return jdbc.queryForObject(
        "select count(*) from outbox_events where sent_at is null", Integer.class);
  }

  @Test
  void aClaimIsDeliveredAnonymouslyAndMarkedSent() throws Exception {
    UUID userId = signUpAndClaimPeles();
    assertThat(unsent()).isEqualTo(1);
    UUID eventId = jdbc.queryForObject("select event_id from outbox_events", UUID.class);

    assertThat(sender.sendBatch()).isEqualTo(1);

    assertThat(unsent()).isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from outbox_events where sent_at is not null", Integer.class))
        .isEqualTo(1);
    assertThat(ADMIN.eventIds()).containsExactly(eventId);
    String body = ADMIN.bodies().get(0);
    assertThat(JsonPath.<String>read(body, "$.events[0].type")).isEqualTo("claim");
    assertThat(JsonPath.<String>read(body, "$.events[0].payload.attractionId"))
        .isEqualTo(peles.toString());
    assertThat(JsonPath.<Integer>read(body, "$.events[0].payload.points")).isEqualTo(10);
    assertThat(body).doesNotContain(userId.toString()).doesNotContainIgnoringCase("userId");
    assertThat(ADMIN.contractErrors()).isEmpty();
    // Nothing left: a second run sends nothing.
    assertThat(sender.sendBatch()).isZero();
    assertThat(ADMIN.bodies()).hasSize(1);
  }

  @Test
  void aFailureKeepsTheRowsUnsentAndTheNextRunDeliversThem() {
    insertClaims(3);
    ADMIN.fail(1);

    assertThat(sender.sendBatch()).isZero();

    assertThat(unsent()).isEqualTo(3);
    assertThat(ADMIN.eventIds()).isEmpty();
    assertThat(sender.sendBatch()).isEqualTo(3);
    assertThat(unsent()).isZero();
    assertThat(ADMIN.eventIds()).hasSize(3);
  }

  @Test
  void aBatchSentAgainAfterALostAnswerIsCountedOnce() {
    insertClaims(4);
    // The admin backend records the events but the answer is lost.
    ADMIN.loseAnswers(1);

    assertThat(sender.sendBatch()).isZero();
    assertThat(unsent()).isEqualTo(4);
    assertThat(ADMIN.eventIds()).hasSize(4);

    assertThat(sender.sendBatch()).isEqualTo(4);

    assertThat(unsent()).isZero();
    assertThat(ADMIN.eventIds()).hasSize(4);
    assertThat(ADMIN.accepted()).isEqualTo(4);
    assertThat(ADMIN.duplicates()).isEqualTo(4);
  }

  @Test
  void aBatchHoldsAtMost500RowsInOrder() {
    insertClaims(1203);

    assertThat(sender.sendBatch()).isEqualTo(500);
    assertThat(sender.sendBatch()).isEqualTo(500);
    assertThat(sender.sendBatch()).isEqualTo(203);
    assertThat(sender.sendBatch()).isZero();

    assertThat(ADMIN.batchSizes()).containsExactly(500, 500, 203);
    assertThat(ADMIN.eventIds()).hasSize(1203);
    assertThat(unsent()).isZero();
    List<UUID> inOrder =
        jdbc.queryForList("select event_id from outbox_events order by id", UUID.class);
    assertThat(ADMIN.sentOrder()).containsExactlyElementsOf(inOrder);
  }

  @Test
  void rowsLockedByAnotherTransactionAreSkipped() {
    insertClaims(3);
    List<Long> ids = jdbc.queryForList("select id from outbox_events order by id", Long.class);

    int sent =
        transaction.execute(status -> {
          // Another instance holds the first row.
          jdbc.queryForList(
              "select id from outbox_events where id = ? for update", Long.class, ids.get(0));
          // The sender uses its own connection and transaction (another thread).
          AtomicReference<Integer> result = new AtomicReference<>();
          Thread other = new Thread(() -> result.set(sender.sendBatch()));
          other.start();
          try {
            other.join();
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
          return result.get();
        });

    assertThat(sent).isEqualTo(2);
    assertThat(unsent()).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select sent_at is null from outbox_events where id = ?",
                Boolean.class,
                ids.get(0)))
        .isTrue();
  }

  /** A fake admin backend: the catalogue, and an events inbox that keeps the ids it has seen. */
  private static final class FakeAdmin implements AutoCloseable {

    private final HttpServer server;
    private final OpenApiInteractionValidator validator =
        OpenApiInteractionValidator.createFor("internal-api.yaml").build();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> contractErrors = new CopyOnWriteArrayList<>();
    private final List<Integer> batchSizes = new CopyOnWriteArrayList<>();
    private final List<UUID> sentOrder = new CopyOnWriteArrayList<>();
    private final Set<UUID> ids = Collections.synchronizedSet(new HashSet<>());
    private volatile String catalogue = "{\"version\":0,\"attractions\":[]}";
    private volatile int failures;
    private volatile int lostAnswers;
    private volatile int accepted;
    private volatile int duplicates;

    FakeAdmin() {
      try {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
      server.createContext(
          "/",
          exchange -> {
            String path = exchange.getRequestURI().getPath();
            int status = 404;
            String answer = "";
            if (path.equals("/internal/v1/attractions")) {
              status = 200;
              answer = catalogue;
            } else if (path.equals("/internal/v1/events")
                && "POST".equals(exchange.getRequestMethod())) {
              String body =
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
              if (failures > 0) {
                failures--;
                status = 500;
              } else {
                bodies.add(body);
                ValidationReport report =
                    validator.validateRequest(
                        SimpleRequest.Builder.post("/internal/v1/events")
                            .withContentType(MediaType.APPLICATION_JSON_VALUE)
                            .withBody(body)
                            .build());
                if (report.hasErrors()) {
                  contractErrors.add(report.toString());
                }
                JsonNode events = JSON.readTree(body).get("events");
                batchSizes.add(events.size());
                int newOnes = 0;
                int seen = 0;
                for (JsonNode event : events) {
                  UUID id = UUID.fromString(event.get("eventId").asText());
                  if (ids.add(id)) {
                    newOnes++;
                    sentOrder.add(id);
                  } else {
                    seen++;
                  }
                }
                accepted += newOnes;
                duplicates += seen;
                if (lostAnswers > 0) {
                  lostAnswers--;
                  status = 500;
                } else {
                  status = 200;
                  answer = "{\"accepted\":" + newOnes + ",\"duplicates\":" + seen + "}";
                }
              }
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
              exchange.getResponseBody().write(bytes);
            }
            exchange.close();
          });
      server.start();
    }

    String url() {
      return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void reset() {
      bodies.clear();
      contractErrors.clear();
      batchSizes.clear();
      sentOrder.clear();
      ids.clear();
      failures = 0;
      lostAnswers = 0;
      accepted = 0;
      duplicates = 0;
    }

    void catalogue(String json) {
      catalogue = json;
    }

    /** The next n calls answer 500 and record nothing. */
    void fail(int n) {
      failures = n;
    }

    /** The next n calls are recorded but answer 500. */
    void loseAnswers(int n) {
      lostAnswers = n;
    }

    List<String> bodies() {
      return new ArrayList<>(bodies);
    }

    List<String> contractErrors() {
      return new ArrayList<>(contractErrors);
    }

    List<Integer> batchSizes() {
      return new ArrayList<>(batchSizes);
    }

    List<UUID> sentOrder() {
      return new ArrayList<>(sentOrder);
    }

    Set<UUID> eventIds() {
      return new HashSet<>(ids);
    }

    int accepted() {
      return accepted;
    }

    int duplicates() {
      return duplicates;
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }
}
