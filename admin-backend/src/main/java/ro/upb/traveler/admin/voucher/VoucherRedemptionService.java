package ro.upb.traveler.admin.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;
import ro.upb.traveler.admin.touristclient.model.RedeemResult;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * The partner scan (AC-33). The store is the one of the signed-in partner, never a value of the
 * request: the token is forwarded to the tourist backend with that store, and the tourist backend
 * marks the voucher as used in one transaction. The answer must come within 2 seconds: the client
 * of this call has short timeouts (see {@code TouristBackendClientConfig}).
 *
 * <p>The tourist backend's 409 {@code code} is passed on ({@code VOUCHER_USED} with {@code usedAt},
 * {@code VOUCHER_EXPIRED} with {@code expiresAt}, {@code WRONG_STORE}, {@code INVALID_VOUCHER}).
 * Anything else that goes wrong with that call is a 502 {@code TOURIST_BACKEND_UNAVAILABLE}. The
 * call carries an {@code Idempotency-Key} (the one of the caller, else a new one): a caller that
 * got the 502 sends the same key again and gets the first answer if the voucher was in fact used.
 *
 * <p>A partner whose store is deactivated cannot scan: 409 {@code STORE_DEACTIVATED}, before the
 * tourist backend is called. The partner's login is not touched.
 *
 * <p>A used voucher writes the audit row {@code voucher.redeem} with the voucher, the reward and
 * the store. The token is never written to the audit log or to the log.
 */
@Service
public class VoucherRedemptionService {

  static final String ACTION = "voucher.redeem";
  static final String ENTITY_TYPE = "voucher";
  static final String NO_STORE = "NO_STORE";
  static final String STORE_DEACTIVATED = "STORE_DEACTIVATED";
  static final String UNAVAILABLE = "TOURIST_BACKEND_UNAVAILABLE";

  private static final Logger log = LoggerFactory.getLogger(VoucherRedemptionService.class);

  private static final Map<String, String> REFUSALS =
      Map.of(
          "VOUCHER_USED", "This voucher was already used.",
          "VOUCHER_EXPIRED", "This voucher has expired.",
          "WRONG_STORE", "This voucher is not valid at your store.",
          "INVALID_VOUCHER", "This is not a valid voucher.");

  private final PartnerRepository partners;
  private final VouchersApi vouchers;
  private final AuditLog audit;
  private final ObjectMapper objectMapper;

  public VoucherRedemptionService(
      PartnerRepository partners, VouchersApi vouchers, AuditLog audit, ObjectMapper objectMapper) {
    this.partners = partners;
    this.vouchers = vouchers;
    this.audit = audit;
    this.objectMapper = objectMapper;
  }

  /**
   * @param idempotencyKey of the caller; a new one is made when null
   * @throws org.springframework.web.ErrorResponseException 403 {@code NO_STORE}, 409 {@code
   *     STORE_DEACTIVATED} (the tourist backend is not called), 409 with the code of the refusal,
   *     502 {@code TOURIST_BACKEND_UNAVAILABLE}
   */
  public RedeemResponse redeem(String qrToken, String idempotencyKey, StaffUser actor) {
    Partner store =
        PartnerService.findStore(partners, actor)
            .orElseThrow(() ->
                ApiErrors.of(
                    HttpStatus.FORBIDDEN,
                    NO_STORE,
                    "Your account has no store yet. Ask Traveler Administration."));
    if (!store.active()) {
      // Same code and status as the other my-store refusals of a deactivated store.
      throw ApiErrors.conflict(
          STORE_DEACTIVATED, "Your store is deactivated, so vouchers cannot be scanned.");
    }
    String key = idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString();

    RedeemResult result;
    try {
      result =
          vouchers.redeemVoucher(new RedeemRequest().qrToken(qrToken).partnerId(store.id()), key);
    } catch (HttpStatusCodeException e) {
      throw failed(e);
    } catch (CallNotPermittedException e) {
      // The touristBackend circuit breaker is open: nothing was sent, the contract code applies.
      log.warn("The tourist backend circuit breaker is open: voucher scan not sent");
      throw unavailable();
    } catch (RestClientException e) {
      // No answer in time, no connection, a broken answer. Never the token in the log.
      log.warn(
          "The tourist backend did not answer the voucher scan: {}", e.getClass().getSimpleName());
      throw unavailable();
    }
    if (result == null || result.getVoucherId() == null || result.getUsedAt() == null) {
      log.warn("The tourist backend answered the voucher scan without a result");
      throw unavailable();
    }

    record(result, store, actor);
    return new RedeemResponse(
        result.getVoucherId(),
        result.getRewardTitle(),
        result.getPointsSpent(),
        result.getIssuedAt().toInstant(),
        result.getUsedAt().toInstant());
  }

  /** The voucher is used already: a failing audit write must not turn that into an error. */
  private void record(RedeemResult result, Partner store, StaffUser actor) {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("voucherId", result.getVoucherId().toString());
    details.put("rewardId", result.getRewardId() == null ? null : result.getRewardId().toString());
    details.put("partnerId", store.id().toString());
    try {
      audit.record(actor.id(), ACTION, ENTITY_TYPE, result.getVoucherId().toString(), details);
    } catch (RuntimeException e) {
      log.error(
          "The audit row of voucher {} could not be written: {}",
          result.getVoucherId(),
          e.getClass().getSimpleName());
    }
  }

  private RuntimeException failed(HttpStatusCodeException e) {
    if (e.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
      JsonNode problem = parse(e.getResponseBodyAsString());
      String code = problem == null ? null : problem.path("code").asText(null);
      if (code != null && REFUSALS.containsKey(code)) {
        Map<String, Object> properties = new LinkedHashMap<>();
        if ("VOUCHER_USED".equals(code)) {
          putInstant(properties, "usedAt", problem);
        } else if ("VOUCHER_EXPIRED".equals(code)) {
          putInstant(properties, "expiresAt", problem);
        }
        return ApiErrors.conflict(code, REFUSALS.get(code), properties);
      }
    }
    log.warn("The tourist backend answered the voucher scan with {}", e.getStatusCode().value());
    return unavailable();
  }

  private static void putInstant(Map<String, Object> properties, String field, JsonNode problem) {
    String text = problem.path(field).asText(null);
    if (text == null) {
      return;
    }
    try {
      properties.put(field, Instant.parse(text));
    } catch (java.time.format.DateTimeParseException e) {
      // The time is only extra information.
    }
  }

  private JsonNode parse(String body) {
    try {
      return body == null || body.isBlank() ? null : objectMapper.readTree(body);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      return null;
    }
  }

  private static RuntimeException unavailable() {
    return ApiErrors.of(
        HttpStatus.BAD_GATEWAY,
        UNAVAILABLE,
        "The voucher could not be checked right now. Nothing was changed; try again.");
  }
}
