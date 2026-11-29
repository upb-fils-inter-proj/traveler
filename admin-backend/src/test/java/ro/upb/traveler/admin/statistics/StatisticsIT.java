package ro.upb.traveler.admin.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** The statistics queries on PostgreSQL, with the summary tables as the migrations create them. */
@SpringBootTest
@Testcontainers
class StatisticsIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Autowired private StatisticsService service;
  @Autowired private JdbcTemplate jdbc;

  private UUID castle;
  private UUID church;
  private UUID removed;

  @BeforeEach
  void setUp() {
    jdbc.update("delete from stats_attraction_daily");
    jdbc.update("delete from stats_reward_daily");
    jdbc.update("delete from stats_routes_daily");
    jdbc.update("delete from attraction_translations");
    jdbc.update("delete from attractions");
    jdbc.update("delete from rewards");
    jdbc.update("delete from partners");
    jdbc.update("delete from staff_users");
    castle = attraction("open", "Castle", "Castel");
    church = attraction("open", null, "Biserica");
    removed = attraction("removed", "Old fort", "Fort");
  }

  private UUID attraction(String status, String en, String ro) {
    UUID id =
        jdbc.queryForObject(
            "insert into attractions (location, point_value, version, status) values ("
                + "ST_SetSRID(ST_MakePoint(25.54, 45.36), 4326)::geography, 10, "
                + "nextval('attraction_version_seq'), ?) returning id",
            UUID.class,
            status);
    if (en != null) {
      translation(id, "en", en);
    }
    translation(id, "ro", ro);
    return id;
  }

  private void translation(UUID id, String lang, String name) {
    jdbc.update(
        "insert into attraction_translations (attraction_id, lang, name, description) "
            + "values (?, ?, ?, 'd')",
        id,
        lang,
        name);
  }

  private void attractionDay(UUID id, String day, int claims, int inclusions) {
    jdbc.update(
        "insert into stats_attraction_daily (attraction_id, day, claims, route_inclusions) "
            + "values (?, ?::date, ?, ?)",
        id,
        day,
        claims,
        inclusions);
  }

  private UUID reward(String title) {
    return jdbc.queryForObject(
        "insert into rewards (title, description, point_cost, voucher_valid_days, version) "
            + "values (?, 'd', 50, 30, nextval('reward_version_seq')) returning id",
        UUID.class,
        title);
  }

  private UUID partner(String store) {
    UUID staff =
        jdbc.queryForObject(
            "insert into staff_users (oidc_issuer, oidc_subject, email, role) values "
                + "('https://auth.example/admin/', ?, ?, 'partner') returning id",
            UUID.class,
            store,
            store + "@example.ro");
    return jdbc.queryForObject(
        "insert into partners (staff_user_id, store_name, address, location, contact_email) "
            + "values (?, ?, 'Strada 1', ST_SetSRID(ST_MakePoint(25.55, 45.35), 4326)::geography, "
            + "'p@example.ro') returning id",
        UUID.class,
        staff,
        store);
  }

  private void rewardDay(UUID reward, UUID partner, String day, int redemptions, int points) {
    jdbc.update(
        "insert into stats_reward_daily (reward_id, partner_id, day, redemptions, points_spent) "
            + "values (?, ?, ?::date, ?, ?)",
        reward,
        partner,
        day,
        redemptions,
        points);
  }

  @Test
  void sumsTheRangeFillsZeroDaysAndOrdersTheAttractionsByName() {
    attractionDay(castle, "2026-11-10", 4, 2);
    attractionDay(castle, "2026-11-12", 3, 0);
    attractionDay(church, "2026-11-10", 1, 5);
    attractionDay(castle, "2026-10-01", 99, 99);
    UUID coffee = reward("Coffee");
    UUID cafe = partner("cafe");
    rewardDay(coffee, cafe, "2026-11-12", 2, 100);
    jdbc.update(
        "insert into stats_routes_daily (day, generated, completed) values ('2026-11-10', 6, 4)");

    StatisticsResponse response =
        service.statistics(null, LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-13"));

    assertThat(response.attractions())
        .containsExactly(
            // No English name: the Romanian one, and the order follows the name shown.
            new StatisticsResponse.AttractionStats(church, "Biserica", 1, 5),
            new StatisticsResponse.AttractionStats(castle, "Castle", 7, 2));
    assertThat(response.days()).hasSize(4);
    assertThat(response.days().get(0))
        .isEqualTo(new StatisticsResponse.DayStats(LocalDate.parse("2026-11-10"), 5, 7, 0, 6, 4));
    assertThat(response.days().get(1).claims()).isZero();
    assertThat(response.days().get(2))
        .isEqualTo(new StatisticsResponse.DayStats(LocalDate.parse("2026-11-12"), 3, 0, 2, 0, 0));
    assertThat(response.days().get(3).claims()).isZero();
    assertThat(response.totals()).isEqualTo(new StatisticsResponse.Totals(8, 7, 2, 100, 6, 4));
  }

  @Test
  void theAttractionFilterNarrowsClaimsAndInclusions() {
    attractionDay(castle, "2026-11-10", 4, 2);
    attractionDay(church, "2026-11-10", 1, 5);

    StatisticsResponse response =
        service.statistics(church, LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-10"));

    assertThat(response.attractions())
        .containsExactly(new StatisticsResponse.AttractionStats(church, "Biserica", 1, 5));
    assertThat(response.days().get(0).claims()).isEqualTo(1);
    assertThat(response.totals().routeInclusions()).isEqualTo(5);
  }

  @Test
  void aRemovedAttractionIsListedOnlyWhenItHadActivityInTheRange() {
    attractionDay(removed, "2026-10-01", 2, 0);

    var quiet =
        service.statistics(null, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-02"));
    var active =
        service.statistics(null, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-02"));

    assertThat(quiet.attractions())
        .extracting(StatisticsResponse.AttractionStats::attractionId)
        .containsExactlyInAnyOrder(castle, church);
    assertThat(active.attractions())
        .extracting(StatisticsResponse.AttractionStats::attractionId)
        .contains(removed);
  }

  @Test
  void rewardStatisticsGroupByRewardAndStoreMostRedeemedFirst() {
    UUID coffee = reward("Coffee");
    UUID tea = reward("Tea");
    UUID cafe = partner("cafe");
    UUID bar = partner("bar");
    rewardDay(coffee, cafe, "2026-11-10", 2, 100);
    rewardDay(coffee, cafe, "2026-11-11", 1, 50);
    rewardDay(coffee, bar, "2026-11-10", 1, 50);
    rewardDay(tea, bar, "2026-11-10", 5, 250);
    rewardDay(tea, bar, "2026-09-10", 9, 450);

    RewardStatisticsResponse response =
        service.rewards(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"));

    assertThat(response.rewards())
        .containsExactly(
            new RewardStatisticsResponse.RewardStats(tea, "Tea", bar, "bar", 5, 250),
            new RewardStatisticsResponse.RewardStats(coffee, "Coffee", cafe, "cafe", 3, 150),
            new RewardStatisticsResponse.RewardStats(coffee, "Coffee", bar, "bar", 1, 50));
    assertThat(response.totals()).isEqualTo(new RewardStatisticsResponse.Totals(9, 450));
  }

  /** AC-53: a year of data for 100 attractions and 25 reward and store pairs, well under 3 s. */
  @Test
  void aYearOfDataIsReadFast() {
    jdbc.update("delete from stats_attraction_daily");
    jdbc.update("delete from attraction_translations");
    jdbc.update("delete from attractions");
    jdbc.update(
        "insert into attractions (location, point_value, version) "
            + "select ST_SetSRID(ST_MakePoint(25.5 + i * 0.001, 45.3), 4326)::geography, 10, "
            + "nextval('attraction_version_seq') from generate_series(1, 100) i");
    jdbc.update(
        "insert into attraction_translations (attraction_id, lang, name, description) "
            + "select id, 'en', 'Attraction ' || id, 'd' from attractions");
    jdbc.update(
        "insert into stats_attraction_daily (attraction_id, day, claims, route_inclusions) "
            + "select a.id, date '2025-11-30' + g, 1 + g % 7, g % 3 "
            + "from attractions a, generate_series(0, 365) g");
    for (int i = 0; i < 5; i++) {
      UUID reward = reward("Reward " + i);
      for (int j = 0; j < 5; j++) {
        UUID store = partner("store-" + i + "-" + j);
        jdbc.update(
            "insert into stats_reward_daily (reward_id, partner_id, day, redemptions, points_spent) "
                + "select ?, ?, date '2025-11-30' + g, 1 + g % 4, 50 * (1 + g % 4) "
                + "from generate_series(0, 365) g",
            reward, store);
      }
    }
    jdbc.update(
        "insert into stats_routes_daily (day, generated, completed) "
            + "select date '2025-11-30' + g, 10, 5 from generate_series(0, 365) g");
    jdbc.execute("analyze");
    LocalDate from = LocalDate.parse("2025-11-30");
    LocalDate to = LocalDate.parse("2026-11-30");
    UUID one = jdbc.queryForObject("select id from attractions limit 1", UUID.class);

    // One warm-up call, then the timed ones.
    service.statistics(null, from, to);
    long start = System.nanoTime();
    StatisticsResponse all = service.statistics(null, from, to);
    StatisticsResponse filtered = service.statistics(one, from, to);
    RewardStatisticsResponse rewards = service.rewards(from, to);
    Duration took = Duration.ofNanos(System.nanoTime() - start);

    assertThat(all.attractions()).hasSize(100);
    assertThat(all.days()).hasSize(366);
    assertThat(all.totals().claims())
        .isEqualTo(
            jdbc.queryForObject("select sum(claims) from stats_attraction_daily", Long.class));
    assertThat(filtered.attractions()).hasSize(1);
    assertThat(rewards.rewards()).hasSize(25);
    assertThat(took).as("three queries over a year of data").isLessThan(Duration.ofMillis(500));
  }
}
