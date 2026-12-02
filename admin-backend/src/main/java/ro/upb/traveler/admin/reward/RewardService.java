package ro.upb.traveler.admin.reward;

import java.text.Collator;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.partner.PartnerService;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.staff.StaffAccountRepository;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * Rewards. Every reward belongs to exactly one store, and only that store creates, edits and
 * deactivates it (partner admins); Traveler Administration only reads. Every change that the
 * tourist backend can see takes the next reward version and writes one audit row, in the same
 * transaction. The store always comes from the signed-in account, never from the request, and a
 * reward of another store is answered like one that does not exist.
 */
@Service
public class RewardService {

  static final String ENTITY_TYPE = "reward";
  static final String ALREADY_REMOVED = "ALREADY_REMOVED";
  static final String STORE_DEACTIVATED = "STORE_DEACTIVATED";
  static final String REWARD_DEACTIVATED = "REWARD_DEACTIVATED";
  static final int MIN_REASON_LENGTH = 10;

  private static final String NOT_YOURS = "The reward is not offered at your store.";

  private final RewardRepository rewards;
  private final PartnerRepository partners;
  private final StaffAccountRepository staff;
  private final AuditLog audit;
  private final TransactionOperations tx;

  public RewardService(
      RewardRepository rewards,
      PartnerRepository partners,
      StaffAccountRepository staff,
      AuditLog audit,
      TransactionOperations tx) {
    this.rewards = rewards;
    this.partners = partners;
    this.staff = staff;
    this.audit = audit;
    this.tx = tx;
  }

  /** Every reward with its store, sorted by title. */
  public List<RewardResponse> list(boolean includeDeactivated) {
    Collator romanian = Collator.getInstance(Locale.forLanguageTag("ro"));
    return rewards.findAll(includeDeactivated).stream()
        .sorted(
            Comparator.comparing((RewardRepository.StoreReward s) -> s.reward().title(), romanian)
                .thenComparing(s -> s.reward().id()))
        .map(RewardResponse::of)
        .toList();
  }

  public RewardResponse get(UUID id) {
    return rewards.findAll(true).stream()
        .filter(s -> s.reward().id().equals(id))
        .findFirst()
        .map(RewardResponse::of)
        .orElseThrow(() -> notFound(id));
  }

  /** A partner admin creates a reward for its own store. */
  public StoreRewardResponse createForMyStore(RewardInput content, StaffUser actor) {
    Partner store = activeStore(actor);
    checkWindow(content);
    UUID id =
        tx.execute(status -> {
          Reward created =
              new Reward(
                  UUID.randomUUID(),
                  store.id(),
                  content.title().trim(),
                  content.description().trim(),
                  content.pointCost(),
                  content.voucherValidDays(),
                  content.availableFrom(),
                  content.availableUntil(),
                  true,
                  rewards.nextVersion(),
                  null,
                  null);
          rewards.insert(created, actor.id());
          Map<String, Object> details = fields(created);
          details.put("partnerId", store.id().toString());
          audit.record(actor.id(), "reward.create", ENTITY_TYPE, created.id().toString(), details);
          return created.id();
        });
    return mine(store, id);
  }

  /** A partner admin edits a reward of its own store. */
  public StoreRewardResponse updateOfMyStore(UUID id, RewardInput input, StaffUser actor) {
    Partner store = activeStore(actor);
    checkWindow(input);
    tx.executeWithoutResult(status -> {
      Reward current = ownedForUpdate(id, store);
      requireActive(current);
      Reward edited =
          current.withContent(
              input.title().trim(),
              input.description().trim(),
              input.pointCost(),
              input.voucherValidDays(),
              input.availableFrom(),
              input.availableUntil());
      Map<String, Object> changes = changes(current, edited);
      if (changes.isEmpty()) {
        return;
      }
      rewards.update(edited.withVersion(rewards.nextVersion()));
      audit.record(actor.id(), "reward.update", ENTITY_TYPE, id.toString(), changes);
    });
    return mine(store, id);
  }

  /**
   * A partner admin deactivates a reward of its own store, with a reason of at least 10 characters.
   * The reward leaves the marketplace; vouchers already issued stay valid (they are in the tourist
   * database). The reason is in the removal history of Traveler Administration.
   */
  public StoreRewardResponse deactivateInMyStore(UUID id, String rawReason, StaffUser actor) {
    Partner store = activeStore(actor);
    String reason = checkReason(rawReason);
    tx.executeWithoutResult(status -> {
      Reward current = ownedForUpdate(id, store);
      requireActive(current);
      rewards.markRemoved(id, store.id(), reason, actor.id());
      rewards.update(current.withActive(false).withVersion(rewards.nextVersion()));
      audit.record(
          actor.id(),
          "reward.deactivate",
          ENTITY_TYPE,
          id.toString(),
          details(
              "partnerId", store.id().toString(),
              "storeName", store.storeName(),
              "reason", reason,
              "removedByRole", actor.role()));
    });
    return mine(store, id);
  }

  /** Every assignment that is currently removed, newest first. */
  public List<RemovalResponse> removals(UUID partnerId, UUID rewardId) {
    Map<UUID, StaffAccount> accounts =
        staff.findAll(true).stream()
            .collect(Collectors.toMap(StaffAccount::id, a -> a, (a, b) -> a));
    return rewards.findRemovals(partnerId, rewardId).stream()
        .map(r -> {
          StaffAccount by = r.removedBy() == null ? null : accounts.get(r.removedBy());
          return new RemovalResponse(
              r.rewardId(),
              r.rewardTitle(),
              r.partnerId(),
              r.storeName(),
              r.reason(),
              r.removedAt(),
              new RemovalResponse.RemovedBy(
                  r.removedBy(), by == null ? null : by.email(), by == null ? null : by.role()));
        })
        .toList();
  }

  /** The rewards of the signed-in account's store, active and deactivated. */
  public List<StoreRewardResponse> myRewards(StaffUser actor) {
    Partner store = PartnerService.requireStore(partners, actor);
    Collator romanian = Collator.getInstance(Locale.forLanguageTag("ro"));
    return rewards.findForPartner(store.id()).stream()
        .sorted(
            Comparator.comparing((RewardRepository.StoreReward s) -> s.reward().title(), romanian)
                .thenComparing(s -> s.reward().id()))
        .map(StoreRewardResponse::of)
        .toList();
  }

  /** The store of the account, which must be active to change its rewards. */
  private Partner activeStore(StaffUser actor) {
    Partner store = PartnerService.requireStore(partners, actor);
    if (!store.active()) {
      throw ApiErrors.conflict(STORE_DEACTIVATED, "Your store is deactivated.");
    }
    return store;
  }

  /** Locks the reward; 404 when it does not exist or belongs to another store. */
  private Reward ownedForUpdate(UUID id, Partner store) {
    Reward reward =
        rewards.findByIdForUpdate(id).orElseThrow(() -> ApiErrors.notFound(NOT_YOURS));
    if (!reward.partnerId().equals(store.id())) {
      throw ApiErrors.notFound(NOT_YOURS);
    }
    return reward;
  }

  private static void requireActive(Reward reward) {
    if (!reward.active()) {
      throw ApiErrors.conflict(
          REWARD_DEACTIVATED, "The reward is deactivated and cannot be changed.");
    }
  }

  private StoreRewardResponse mine(Partner store, UUID rewardId) {
    return rewards.findForPartner(store.id()).stream()
        .filter(s -> s.reward().id().equals(rewardId))
        .findFirst()
        .map(StoreRewardResponse::of)
        .orElseThrow();
  }

  private static void checkWindow(RewardInput input) {
    if (input.availableFrom() != null
        && input.availableUntil() != null
        && !input.availableUntil().isAfter(input.availableFrom())) {
      throw ApiErrors.invalid("availableUntil", "must be after availableFrom");
    }
  }

  /** The reason without the spaces around it; at least 10 characters. */
  static String checkReason(String reason) {
    String trimmed = reason == null ? "" : reason.trim();
    if (trimmed.length() < MIN_REASON_LENGTH) {
      throw ApiErrors.invalid("reason", "must have at least " + MIN_REASON_LENGTH + " characters");
    }
    return trimmed;
  }

  private static RuntimeException notFound(UUID id) {
    return ApiErrors.notFound("No reward with id " + id + ".");
  }

  private static Map<String, Object> fields(Reward r) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("title", r.title());
    fields.put("description", r.description());
    fields.put("pointCost", r.pointCost());
    fields.put("voucherValidDays", r.voucherValidDays());
    fields.put("availableFrom", r.availableFrom() == null ? null : r.availableFrom().toString());
    fields.put("availableUntil", r.availableUntil() == null ? null : r.availableUntil().toString());
    fields.put("status", r.status());
    return fields;
  }

  /** The fields that differ, as {"field": {"from": old, "to": new}}. */
  private static Map<String, Object> changes(Reward before, Reward after) {
    Map<String, Object> old = fields(before);
    Map<String, Object> changes = new LinkedHashMap<>();
    fields(after)
        .forEach((field, value) -> {
          Object previous = old.get(field);
          if (!Objects.equals(previous, value)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("from", previous);
            change.put("to", value);
            changes.put(field, change);
          }
        });
    return changes;
  }

  private static Map<String, Object> details(Object... pairs) {
    Map<String, Object> details = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      details.put((String) pairs[i], pairs[i + 1]);
    }
    return details;
  }
}
