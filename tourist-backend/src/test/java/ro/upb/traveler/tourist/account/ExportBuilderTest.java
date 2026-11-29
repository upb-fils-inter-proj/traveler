package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.account.ExportData.Account;
import ro.upb.traveler.tourist.account.ExportData.Claim;
import ro.upb.traveler.tourist.account.ExportData.DeviceToken;
import ro.upb.traveler.tourist.account.ExportData.LedgerEntry;
import ro.upb.traveler.tourist.account.ExportData.Location;
import ro.upb.traveler.tourist.account.ExportData.Profile;
import ro.upb.traveler.tourist.account.ExportData.Route;
import ro.upb.traveler.tourist.account.ExportData.Stop;
import ro.upb.traveler.tourist.account.ExportData.Voucher;

class ExportBuilderTest {

  private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
  private static final ObjectMapper JSON =
      JsonMapper.builder()
          .findAndAddModules()
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
          .build();

  private final UUID userId = UUID.randomUUID();
  private final UUID exportId = UUID.randomUUID();
  private final UUID attraction = UUID.randomUUID();
  private final UUID route = UUID.randomUUID();
  private final UUID voucher = UUID.randomUUID();
  private final ExportBuilder builder = new ExportBuilder(JSON);

  private ExportData data() {
    return new ExportData(
        new Account(userId, "active", NOW.minusSeconds(86400), NOW.minusSeconds(60)),
        new Profile("Ana", "Popescu", "+40712345123", NOW, NOW, "ro", 40),
        List.of(new LedgerEntry(50, "claim", attraction, null, null, NOW.minusSeconds(3600))),
        List.of(new Claim(attraction, NOW.minusSeconds(3600), 50, "scan", 12.5)),
        List.of(
            new Route(
                route,
                60,
                "active",
                "2026-12-10",
                null,
                List.of(new Stop(1, attraction, "Castle", 50)))),
        List.of(
            new Voucher(
                voucher,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Coffee",
                "Cafe",
                "Main St 1",
                10,
                NOW,
                NOW.plusSeconds(86400),
                null)),
        List.of(new Location(45.36, 25.54, 8.0, NOW.minusSeconds(120))),
        List.of(
            new DeviceToken(
                UUID.randomUUID(), "android", "fcm-token-0123456789abcdef", NOW, null)));
  }

  private JsonNode built() throws Exception {
    return JSON.readTree(new String(builder.build(data(), exportId, NOW), StandardCharsets.UTF_8));
  }

  @Test
  void theDocumentHasEveryPartOfTheUsersData() throws Exception {
    JsonNode document = built();

    assertThat(document.get("formatVersion").asInt()).isEqualTo(1);
    assertThat(document.get("exportId").asText()).isEqualTo(exportId.toString());
    assertThat(document.get("generatedAt").asText()).isEqualTo("2026-12-10T10:00:00Z");
    assertThat(document.get("account").get("id").asText()).isEqualTo(userId.toString());
    assertThat(document.get("profile").get("firstName").asText()).isEqualTo("Ana");
    assertThat(document.get("profile").get("phone").asText()).isEqualTo("+40712345123");
    assertThat(document.get("pointsLedger").get(0).get("delta").asInt()).isEqualTo(50);
    assertThat(document.get("claims").get(0).get("attractionId").asText())
        .isEqualTo(attraction.toString());
    assertThat(document.get("routes").get(0).get("stops").get(0).get("name").asText())
        .isEqualTo("Castle");
    assertThat(document.get("vouchers").get(0).get("rewardTitle").asText()).isEqualTo("Coffee");
    assertThat(document.get("locations").get(0).get("latitude").asDouble()).isEqualTo(45.36);
  }

  @Test
  void aVoucherHasNoTokenHash() throws Exception {
    String text = new String(builder.build(data(), exportId, NOW), StandardCharsets.UTF_8);

    assertThat(text.toLowerCase()).doesNotContain("hash").doesNotContain("token_hash");
    assertThat(built().get("vouchers").get(0).fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder(
            "id",
            "rewardId",
            "partnerId",
            "rewardTitle",
            "partnerName",
            "partnerAddress",
            "pointsSpent",
            "issuedAt",
            "expiresAt",
            "usedAt");
  }

  @Test
  void aDeviceTokenIsMasked() throws Exception {
    String text = new String(builder.build(data(), exportId, NOW), StandardCharsets.UTF_8);

    assertThat(text).doesNotContain("fcm-token-0123456789abcdef");
    assertThat(built().get("deviceTokens").get(0).get("tokenMasked").asText())
        .isEqualTo("****cdef");
    assertThat(built().get("deviceTokens").get(0).has("token")).isFalse();
  }

  @Test
  void aShortTokenIsHiddenCompletely() {
    assertThat(ExportBuilder.maskToken("abcd1234")).isEqualTo("****");
    assertThat(ExportBuilder.maskToken(null)).isEqualTo("****");
  }

  @Test
  void theSignInIdentityIsNotInTheDocument() throws Exception {
    assertThat(built().get("account").fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("id", "status", "createdAt", "lastLoginAt");
  }

  @Test
  void aTouristWithoutAProfileGetsAnEmptyProfileAndEmptyLists() throws Exception {
    ExportData empty =
        new ExportData(
            new Account(userId, "profile_pending", NOW, null),
            null,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of());

    JsonNode document = JSON.readTree(builder.build(empty, exportId, NOW));

    assertThat(document.get("profile").isNull()).isTrue();
    assertThat(document.get("locations").isEmpty()).isTrue();
    assertThat(document.get("deviceTokens").isEmpty()).isTrue();
  }
}
