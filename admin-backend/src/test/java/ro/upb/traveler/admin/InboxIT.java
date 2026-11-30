package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.admin.testsupport.ServiceTokens;

/** POST /internal/v1/events on PostgreSQL: the inbox table and the claim counters. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class InboxIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;

  private UUID attraction;

  @BeforeEach
  void setUp() {
    jdbc.update("delete from stats_attraction_daily");
    jdbc.update("delete from stats_reward_daily");
    jdbc.update("delete from stats_routes_daily");
    jdbc.update("delete from inbox_events");
    attraction = UUID.randomUUID();
    jdbc.update(
        """
        insert into attractions (id, location, point_value, version)
        values (?, ST_SetSRID(ST_MakePoint(25.54, 45.36), 4326)::geography, 10,
                nextval('attraction_version_seq'))
        """,
        attraction);
  }

  private String event(UUID id, String occurredAt, UUID attractionId) {
    return """
    {"eventId":"%s","type":"claim","occurredAt":"%s",
     "payload":{"attractionId":"%s","points":10}}
    """
        .formatted(id, occurredAt, attractionId);
  }

  private String batch(String... events) {
    return "{\"events\":[" + String.join(",", events) + "]}";
  }

  private int claims(String day) {
    return jdbc.query(
        "select claims from stats_attraction_daily where attraction_id = ? and day = ?::date",
        rs -> rs.next() ? rs.getInt(1) : 0,
        attraction,
        day);
  }

  @Test
  void aBatchSentTwiceIsCountedOnce() throws Exception {
    String body =
        batch(
            event(UUID.randomUUID(), "2026-11-29T10:00:00Z", attraction),
            event(UUID.randomUUID(), "2026-11-29T11:00:00Z", attraction));

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(2))
        .andExpect(jsonPath("$.duplicates").value(0));
    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(0))
        .andExpect(jsonPath("$.duplicates").value(2));

    assertThat(claims("2026-11-29")).isEqualTo(2);
    assertThat(jdbc.queryForObject("select count(*) from inbox_events", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void claimsAreGroupedByTheBucharestDay() throws Exception {
    String body =
        batch(
            event(UUID.randomUUID(), "2026-11-29T21:59:00Z", attraction),
            event(UUID.randomUUID(), "2026-11-29T22:01:00Z", attraction));

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk());

    assertThat(claims("2026-11-29")).isEqualTo(1);
    assertThat(claims("2026-11-30")).isEqualTo(1);
  }

  @Test
  void aClaimForAnUnknownAttractionDoesNotBreakTheBatch() throws Exception {
    UUID id = UUID.randomUUID();
    String body =
        batch(
            event(id, "2026-11-29T10:00:00Z", UUID.randomUUID()),
            event(UUID.randomUUID(), "2026-11-29T10:00:00Z", attraction));

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(2));

    assertThat(claims("2026-11-29")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from inbox_events where event_id = ?", Integer.class, id))
        .isEqualTo(1);
  }

  private void send(String body) throws Exception {
    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk());
  }

  private String routeEvent(String type, UUID id, String occurredAt, String... attractionIds) {
    String ids =
        java.util.Arrays.stream(attractionIds)
            .map(a -> "\"" + a + "\"")
            .collect(java.util.stream.Collectors.joining(","));
    return """
    {"eventId":"%s","type":"%s","occurredAt":"%s",
     "payload":{"attractionIds":[%s],"durationMinutes":120}}
    """
        .formatted(id, type, occurredAt, ids);
  }

  private int inclusions(String day) {
    return jdbc.query(
        "select route_inclusions from stats_attraction_daily where attraction_id = ? and day = ?::date",
        rs -> rs.next() ? rs.getInt(1) : 0,
        attraction,
        day);
  }

  private int routes(String column, String day) {
    return jdbc.query(
        "select " + column + " from stats_routes_daily where day = ?::date",
        rs -> rs.next() ? rs.getInt(1) : 0,
        day);
  }

  @Test
  void routeEventsCountInclusionsAndRoutesOnceAndSkipUnknownAttractions() throws Exception {
    UUID generated = UUID.randomUUID();
    String body =
        batch(
            routeEvent(
                "route_generated",
                generated,
                "2026-11-29T22:30:00Z",
                attraction.toString(),
                UUID.randomUUID().toString()),
            routeEvent(
                "route_completed",
                UUID.randomUUID(),
                "2026-11-30T10:00:00Z",
                attraction.toString()));

    send(body);
    send(body);

    assertThat(inclusions("2026-11-30")).isEqualTo(1);
    assertThat(routes("generated", "2026-11-30")).isEqualTo(1);
    assertThat(routes("completed", "2026-11-30")).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from inbox_events", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void aRouteWithTheSameAttractionTwiceCountsItOnce() throws Exception {
    send(
        batch(
            routeEvent(
                "route_generated",
                UUID.randomUUID(),
                "2026-11-29T10:00:00Z",
                attraction.toString(),
                attraction.toString())));

    assertThat(inclusions("2026-11-29")).isEqualTo(1);
  }

  @Test
  void redemptionsAddUpPerRewardStoreAndDayAndSkipUnknownIds() throws Exception {
    UUID staff =
        jdbc.queryForObject(
            "insert into staff_users (oidc_issuer, oidc_subject, email, role) values "
                + "('https://auth.example/admin/', 'p-inbox', 'p-inbox@example.ro', 'partner') returning id",
            UUID.class);
    UUID store =
        jdbc.queryForObject(
            "insert into partners (staff_user_id, store_name, address, location, contact_email) "
                + "values (?, 'Cafe', 'Strada 1', ST_SetSRID(ST_MakePoint(25.55, 45.35), 4326)::geography, "
                + "'c@example.ro') returning id",
            UUID.class,
            staff);
    UUID reward =
        jdbc.queryForObject(
            "insert into rewards (title, description, point_cost, voucher_valid_days, version) "
                + "values ('Coffee', 'd', 150, 30, nextval('reward_version_seq')) returning id",
            UUID.class);
    String template =
        """
        {"eventId":"%s","type":"redemption","occurredAt":"%s",
         "payload":{"rewardId":"%s","partnerId":"%s","points":%d}}
        """;
    String body =
        batch(
            template.formatted(UUID.randomUUID(), "2026-11-29T10:00:00Z", reward, store, 150),
            template.formatted(UUID.randomUUID(), "2026-11-29T11:00:00Z", reward, store, 150),
            template.formatted(
                UUID.randomUUID(), "2026-11-29T11:00:00Z", UUID.randomUUID(), store, 150));

    send(body);
    send(body);

    var row =
        jdbc.queryForMap(
            "select redemptions, points_spent from stats_reward_daily "
                + "where reward_id = ? and partner_id = ? and day = '2026-11-29'",
            reward,
            store);
    assertThat(row.get("redemptions")).isEqualTo(2);
    assertThat(row.get("points_spent")).isEqualTo(300);
    assertThat(jdbc.queryForObject("select count(*) from stats_reward_daily", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from inbox_events", Integer.class))
        .isEqualTo(3);
  }

  @Test
  void anUnknownTypeIsRejectedAndNothingIsRecorded() throws Exception {
    String body =
        batch(
            event(UUID.randomUUID(), "2026-11-29T10:00:00Z", attraction),
            """
            {"eventId":"%s","type":"teleport","occurredAt":"2026-11-29T10:00:00Z","payload":{}}
            """
                .formatted(UUID.randomUUID()));

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    assertThat(jdbc.queryForObject("select count(*) from inbox_events", Integer.class)).isZero();
    assertThat(claims("2026-11-29")).isZero();
  }

  @Test
  void aBadEventAfterGoodOnesRollsBackTheWholeBatch() throws Exception {
    // Valid for the contract, but a claim without points: rejected before anything is written.
    String bad =
        """
        {"eventId":"%s","type":"claim","occurredAt":"2026-11-29T10:00:00Z",
         "payload":{"attractionId":"%s"}}
        """
            .formatted(UUID.randomUUID(), attraction);
    String body = batch(event(UUID.randomUUID(), "2026-11-29T10:00:00Z", attraction), bad);

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    assertThat(jdbc.queryForObject("select count(*) from inbox_events", Integer.class)).isZero();
  }

  @Test
  void twoBatchesWithTheSameEventAtTheSameTimeCountItOnce() throws Exception {
    String body = batch(event(UUID.randomUUID(), "2026-11-29T10:00:00Z", attraction));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<Integer>> accepted =
          List.of(pool.submit(() -> send(go, body)), pool.submit(() -> send(go, body)));
      go.countDown();
      int total = 0;
      for (Future<Integer> f : accepted) {
        total += f.get();
      }
      assertThat(total).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }

    assertThat(claims("2026-11-29")).isEqualTo(1);
  }

  private int send(CountDownLatch go, String body) throws Exception {
    go.await();
    String json =
        mvc.perform(
                post("/internal/v1/events")
                    .with(ServiceTokens.touristBackend())
                    .contentType(APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return com.jayway.jsonpath.JsonPath.read(json, "$.accepted");
  }
}
