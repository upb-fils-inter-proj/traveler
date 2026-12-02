package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.HttpClientErrorException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.admin.testsupport.ServiceTokens;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;

/**
 * The partner's own store on PostgreSQL with the real SQL: the statistics from stats_reward_daily
 * (filled by the redemption events of the tourist backend) for each store apart, and the audit row
 * of a voucher scan. The tourist backend is mocked.
 */
@SpringBootTest(properties = "traveler.security.issuer=" + PartnerStoreIT.ISSUER)
@AutoConfigureMockMvc
@Testcontainers
class PartnerStoreIT {

  static final String ISSUER = "https://auth.test/application/o/traveler-admin/";
  private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
  private static final String TOKEN = "TRVV1.SECRET-PAYLOAD.SECRET-SIGNATURE";

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @MockitoBean private VouchersApi tourist;

  private UUID storeA;
  private UUID storeB;
  private UUID coffee;
  private UUID cake;

  @BeforeEach
  void setUp() {
    jdbc.update("delete from stats_reward_daily");
    jdbc.update("delete from inbox_events");
    jdbc.update("delete from reward_assignments");
    jdbc.update("delete from redemptions_log");
    jdbc.update("delete from rewards");
    jdbc.update("delete from audit_log");
    jdbc.update("delete from staff_users");
    jdbc.update("delete from partners");
    storeA = store("sub-a", "a@example.ro", "Cafe A");
    storeB = store("sub-b", "b@example.ro", "Cafe B");
    coffee = reward("Coffee", storeA);
    cake = reward("Cake", storeA);
  }

  /**
   * A store with two accounts: a partner ({@code subject}) and a partner admin ({@code subject}
   * with "-admin" added).
   */
  private UUID store(String subject, String email, String name) {
    UUID store =
        jdbc.queryForObject(
            """
            insert into partners (store_name, address, location, contact_email)
            values (?, 'Strada 1', ST_SetSRID(ST_MakePoint(25.59, 45.64), 4326)::geography, ?)
            returning id
            """,
            UUID.class,
            name,
            email);
    jdbc.update(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role, partner_id)"
            + " values (?, ?, ?, 'partner', ?), (?, ?, ?, 'partner_admin', ?)",
        ISSUER,
        subject,
        email,
        store,
        ISSUER,
        subject + "-admin",
        "admin-" + email,
        store);
    return store;
  }

  private UUID reward(String title, UUID store) {
    UUID reward =
        jdbc.queryForObject(
            """
            insert into rewards (partner_id, title, description, point_cost, voucher_valid_days, version)
            values (?, ?, 'A reward', 100, 30, nextval('reward_version_seq')) returning id
            """,
            UUID.class,
            store,
            title);
    jdbc.update(
        "insert into reward_assignments (reward_id, partner_id) values (?, ?)", reward, store);
    return reward;
  }

  private static JwtRequestPostProcessor as(String subject) {
    return jwt().jwt(j -> j.issuer(ISSUER).subject(subject));
  }

  private void redemptions(String occurredAt, UUID reward, UUID store, int points)
      throws Exception {
    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(JSON)
                .content(
                    """
                    {"events":[{"eventId":"%s","type":"redemption","occurredAt":"%s",
                     "payload":{"rewardId":"%s","partnerId":"%s","points":%d}}]}
                    """
                        .formatted(UUID.randomUUID(), occurredAt, reward, store, points)))
        .andExpect(status().isOk());
  }

  // ---- statistics ----

  @Test
  void theStatisticsOfAStoreCountItsOwnRedemptionsPerRewardAndBucharestDay() throws Exception {
    // 22:30 UTC on 9 December is 10 December in Bucharest.
    redemptions("2026-12-09T22:30:00Z", coffee, storeA, 150);
    redemptions("2026-12-10T08:00:00Z", coffee, storeA, 150);
    redemptions("2026-12-10T09:00:00Z", cake, storeA, 80);
    redemptions("2026-12-10T09:00:00Z", coffee, storeB, 150);
    redemptions("2026-12-10T10:00:00Z", coffee, storeB, 150);
    redemptions("2026-12-10T11:00:00Z", coffee, storeB, 150);
    // Unknown reward: recorded by the inbox, not counted.
    redemptions("2026-12-10T12:00:00Z", UUID.randomUUID(), storeA, 150);

    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-09")
                .param("to", "2026-12-11")
                .with(as("sub-a")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards", hasSize(2)))
        .andExpect(jsonPath("$.rewards[0].rewardId").value(coffee.toString()))
        .andExpect(jsonPath("$.rewards[0].title").value("Coffee"))
        .andExpect(jsonPath("$.rewards[0].redemptions").value(2))
        .andExpect(jsonPath("$.rewards[0].pointsSpent").value(300))
        .andExpect(jsonPath("$.rewards[1].rewardId").value(cake.toString()))
        .andExpect(jsonPath("$.rewards[1].redemptions").value(1))
        .andExpect(jsonPath("$.days", hasSize(3)))
        .andExpect(jsonPath("$.days[0].redemptions").value(0))
        .andExpect(jsonPath("$.days[1].day").value("2026-12-10"))
        .andExpect(jsonPath("$.days[1].redemptions").value(3))
        .andExpect(jsonPath("$.days[2].redemptions").value(0));
    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-09")
                .param("to", "2026-12-11")
                .param("partnerId", storeA.toString())
                .with(as("sub-b")))
        .andExpect(jsonPath("$.rewards", hasSize(1)))
        .andExpect(jsonPath("$.rewards[0].redemptions").value(3))
        .andExpect(jsonPath("$.rewards[0].pointsSpent").value(450));
  }

  @Test
  void thePartnerAdminOfAStoreSeesTheSameStatisticsAndScansForTheSameStore() throws Exception {
    redemptions("2026-12-10T08:00:00Z", coffee, storeA, 150);
    redemptions("2026-12-10T09:00:00Z", coffee, storeB, 150);
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used(UUID.randomUUID(), coffee));

    mvc.perform(
            get("/admin/my-store/statistics")
                .param("from", "2026-12-09")
                .param("to", "2026-12-11")
                .with(as("sub-a-admin")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards", hasSize(1)))
        .andExpect(jsonPath("$.rewards[0].redemptions").value(1));
    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(as("sub-a-admin"))
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN + "\"}"))
        .andExpect(status().isOk());
    org.mockito.ArgumentCaptor<RedeemRequest> request =
        org.mockito.ArgumentCaptor.forClass(RedeemRequest.class);
    org.mockito.Mockito.verify(tourist).redeemVoucher(request.capture(), anyString());
    assertThat(request.getValue().getPartnerId()).isEqualTo(storeA);
  }

  @Test
  void aRedemptionBatchSentTwiceIsCountedOnce() throws Exception {
    String body =
        """
        {"events":[{"eventId":"%s","type":"redemption","occurredAt":"2026-12-10T08:00:00Z",
         "payload":{"rewardId":"%s","partnerId":"%s","points":150}}]}
        """
            .formatted(UUID.randomUUID(), coffee, storeA);
    for (int i = 0; i < 2; i++) {
      mvc.perform(
              post("/internal/v1/events")
                  .with(ServiceTokens.touristBackend())
                  .contentType(JSON)
                  .content(body))
          .andExpect(status().isOk());
    }

    assertThat(
            jdbc.queryForObject(
                "select sum(redemptions) from stats_reward_daily where partner_id = ?",
                Integer.class,
                storeA))
        .isEqualTo(1);
  }

  @Test
  void aStatisticsRequestFromAnAccountWithoutAStoreIs404() throws Exception {
    jdbc.update(
        "insert into staff_users (oidc_issuer, oidc_subject, email, role)"
            + " values (?, 'sub-none', 'none@example.ro', 'partner')",
        ISSUER);

    mvc.perform(get("/admin/my-store/statistics").with(as("sub-none")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NO_STORE"));
  }

  // ---- the scan ----

  private static RedeemResult used(UUID voucher, UUID reward) {
    return new RedeemResult()
        .voucherId(voucher)
        .rewardId(reward)
        .rewardTitle("Coffee")
        .pointsSpent(150)
        .issuedAt(OffsetDateTime.parse("2026-12-01T09:30:00Z"))
        .usedAt(OffsetDateTime.parse("2026-12-05T14:02:11Z"));
  }

  @Test
  void aScanWritesTheAuditRowWithVoucherRewardAndStoreButNotTheToken() throws Exception {
    UUID voucher = UUID.randomUUID();
    when(tourist.redeemVoucher(any(), anyString())).thenReturn(used(voucher, coffee));

    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(as("sub-a"))
                .header("Idempotency-Key", "scan-1")
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.voucherId").value(voucher.toString()))
        .andExpect(jsonPath("$.usedAt").value("2026-12-05T14:02:11Z"));

    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "select actor_staff_id, entity_type, entity_id, details::text as details"
                + " from audit_log where action = 'voucher.redeem'");
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.get(0);
    assertThat(row.get("entity_type")).isEqualTo("voucher");
    assertThat(row.get("entity_id")).isEqualTo(voucher.toString());
    assertThat(row.get("actor_staff_id"))
        .isEqualTo(
            jdbc.queryForObject(
                "select id from staff_users where oidc_subject = 'sub-a'", UUID.class));
    String details = row.get("details").toString();
    assertThat(details)
        .contains(voucher.toString(), coffee.toString(), storeA.toString())
        .doesNotContain("SECRET")
        .doesNotContain("scan-1");
    org.mockito.ArgumentCaptor<RedeemRequest> request =
        org.mockito.ArgumentCaptor.forClass(RedeemRequest.class);
    org.mockito.Mockito.verify(tourist).redeemVoucher(request.capture(), anyString());
    assertThat(request.getValue().getPartnerId()).isEqualTo(storeA);
  }

  @Test
  void aRefusedScanWritesNoAuditRowAndTheCodeIsPassedOn() throws Exception {
    HttpClientErrorException wrongStore =
        HttpClientErrorException.create(
            HttpStatus.CONFLICT,
            "Conflict",
            HttpHeaders.EMPTY,
            "{\"code\":\"WRONG_STORE\"}".getBytes(StandardCharsets.UTF_8),
            StandardCharsets.UTF_8);
    when(tourist.redeemVoucher(any(), anyString())).thenThrow(wrongStore);

    mvc.perform(
            post("/admin/my-store/vouchers/redeem")
                .with(as("sub-b"))
                .contentType(JSON)
                .content("{\"qrToken\": \"" + TOKEN + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("WRONG_STORE"));

    assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
  }
}
