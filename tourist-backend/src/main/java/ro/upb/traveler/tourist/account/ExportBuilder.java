package ro.upb.traveler.tourist.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Turns the data of a tourist into the JSON document of a data export (AC-44): profile, points
 * ledger, claims, routes with their stops, vouchers, locations of the last 30 days and device
 * tokens. What it leaves out on purpose: the token hash of a voucher (a credential, and not
 * personal data), the identity at the sign-in provider (a technical id), and the full device tokens
 * (masked, they are credentials of the push service).
 */
class ExportBuilder {

  /** Version of the layout of the document, for tourists and tools that read it. */
  static final int FORMAT_VERSION = 1;

  private final ObjectMapper json;

  ExportBuilder(ObjectMapper json) {
    this.json = json;
  }

  byte[] build(ExportData data, UUID exportId, Instant generatedAt) {
    try {
      return json.writerWithDefaultPrettyPrinter()
          .writeValueAsString(document(data, exportId, generatedAt))
          .getBytes(StandardCharsets.UTF_8);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("The export could not be written as JSON", e);
    }
  }

  Map<String, Object> document(ExportData data, UUID exportId, Instant generatedAt) {
    Map<String, Object> document = new LinkedHashMap<>();
    document.put("formatVersion", FORMAT_VERSION);
    document.put("exportId", exportId);
    document.put("generatedAt", generatedAt);
    document.put("account", data.account());
    document.put("profile", data.profile());
    document.put("pointsLedger", data.pointsLedger());
    document.put("claims", data.claims());
    document.put("routes", data.routes());
    document.put("vouchers", data.vouchers());
    document.put("locations", data.locations());
    document.put("deviceTokens", data.deviceTokens().stream().map(ExportBuilder::masked).toList());
    return document;
  }

  private static Map<String, Object> masked(ExportData.DeviceToken token) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", token.id());
    out.put("platform", token.platform());
    out.put("tokenMasked", maskToken(token.token()));
    out.put("createdAt", token.createdAt());
    out.put("lastUsedAt", token.lastUsedAt());
    return out;
  }

  /** The last 4 characters behind stars; a short token is hidden completely. */
  static String maskToken(String token) {
    if (token == null || token.length() <= 8) {
      return "****";
    }
    return "****" + token.substring(token.length() - 4);
  }
}
