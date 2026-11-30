package ro.upb.traveler.admin.reward;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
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
 * Rewards, their assignment to partner stores and the removals. Every change that the tourist
 * backend can see takes the next reward version and writes one audit row, in the same transaction.
 * A partner only ever acts on the store whose account it is: the store comes from the token, never
 * from the request.
 */
@Service
public class RewardService {

  static final String ENTITY_TYPE = "reward";
  static final String PARTNER_DEACTIVATED = "PARTNER_DEACTIVATED";
  static final String ALREADY_REMOVED = "ALREADY_REMOVED";
  static final String STORE_DEACTIVATED = "STORE_DEACTIVATED";
  static final int MIN_REASON_LENGTH = 10;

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

  /** Sorted by title. */
  public List<RewardResponse> list(boolean includeDeactivated) {
    Collator romanian = Collator.getInstance(Locale.forLanguageTag("ro"));
    List<Reward> found =
        rewards.findAll(includeDeactivated).stream()
            .sorted(Comparator.comparing(Reward::title, romanian).thenComparing(Reward::id))
            .toList();
    Map<UUID, List<Assignment>> assignments =
        rewards.assignmentsOf(found.stream().map(Reward::id).toList());
    return found.stream()
        .map(r -> RewardResponse.of(r, assignments.getOrDefault(r.id(), List.of())))
        .toList();
  }

  public RewardResponse get(UUID id) {
    return response(require(id));
  }

  public RewardResponse create(CreateRewardInput input, StaffUser actor) {
    RewardInput content = input.reward();
    checkWindow(content);
    List<UUID> partnerIds = input.partners();
    List<Partner> stores = activeStores(partnerIds);
    UUID id =
        tx.execute(status -> {
          Reward created =
              new Reward(
                  UUID.randomUUID(),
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
          stores.forEach(store -> rewards.assign(created.id(), store.id()));
          Map<String, Object> details = fields(created);
          details.put("partnerIds", partnerIds.stream().map(UUID::toString).toList());
          audit.record(actor.id(), "reward.create", ENTITY_TYPE, created.id().toString(), details);
          return created.id();
        });
    return get(id);
  }

  public RewardResponse update(UUID id, RewardInput input, StaffUser actor) {
    checkWindow(input);
    return change(
        id,
        "reward.update",
        actor,
        current ->
            current.withContent(
                input.title().trim(),
                input.description().trim(),
                input.pointCost(),
                input.voucherValidDays(),
                input.availableFrom(),
                input.availableUntil()));
  }

  /** Deactivating hides the reward from the marketplace; issued vouchers are not touched. */
  public RewardResponse changeStatus(UUID id, String status, StaffUser actor) {
    boolean active = Reward.ACTIVE.equals(status);
    return change(id, "reward.status", actor, current -> current.withActive(active));
  }

  /** Adds stores; a store that had removed the reward gets it again. */
  public RewardResponse assign(UUID id, List<UUID> requested, StaffUser actor) {
    List<UUID> partnerIds = requested.stream().distinct().toList();
    require(id);
    List<Partner> stores = activeStores(partnerIds);
    tx.executeWithoutResult(status -> {
      Reward current = rewards.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
      List<Partner> added =
          stores.stream()
              .filter(store ->
                  rewards.findAssignment(id, store.id()).map(a -> !a.active()).orElse(true))
              .toList();
      if (added.isEmpty()) {
        return;
      }
      added.forEach(store -> rewards.assign(id, store.id()));
      rewards.update(current.withVersion(rewards.nextVersion()));
      audit.record(
          actor.id(),
          "reward.assign",
          ENTITY_TYPE,
          id.toString(),
          details("partnerIds", added.stream().map(p -> p.id().toString()).toList()));
    });
    return get(id);
  }

  /** Traveler Administration takes the reward away from one store. */
  public RewardResponse removeFromStore(UUID id, UUID partnerId, String reason, StaffUser actor) {
    require(id);
    Partner store =
        partners
            .findById(partnerId)
            .orElseThrow(() -> ApiErrors.notFound("There is no partner " + partnerId + "."));
    removeAssignment(id, store, reason, actor, "The reward is not assigned to this store.");
    return get(id);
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

  /** The rewards of the partner's own store, active and removed. */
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

  /** A partner removes a reward from its own store, with a reason. Other stores are not touched. */
  public StoreRewardResponse removeFromMyStore(UUID rewardId, String reason, StaffUser actor) {
    Partner store = PartnerService.requireStore(partners, actor);
    if (!store.active()) {
      throw ApiErrors.conflict(STORE_DEACTIVATED, "Your store is deactivated.");
    }
    removeAssignment(rewardId, store, reason, actor, "The reward is not offered at your store.");
    return rewards.findForPartner(store.id()).stream()
        .filter(s -> s.reward().id().equals(rewardId))
        .findFirst()
        .map(StoreRewardResponse::of)
        .orElseThrow();
  }

  private void removeAssignment(
      UUID rewardId, Partner store, String rawReason, StaffUser actor, String notFound) {
    String reason = checkReason(rawReason);
    tx.executeWithoutResult(status -> {
      Reward reward =
          rewards.findByIdForUpdate(rewardId).orElseThrow(() -> ApiErrors.notFound(notFound));
      Assignment assignment =
          rewards
              .findAssignment(rewardId, store.id())
              .orElseThrow(() -> ApiErrors.notFound(notFound));
      if (!assignment.active()) {
        throw ApiErrors.conflict(ALREADY_REMOVED, "The reward is already removed from this store.");
      }
      rewards.markRemoved(rewardId, store.id(), reason, actor.id());
      rewards.update(reward.withVersion(rewards.nextVersion()));
      audit.record(
          actor.id(),
          "reward.assignment-removed",
          ENTITY_TYPE,
          rewardId.toString(),
          details(
              "partnerId", store.id().toString(),
              "storeName", store.storeName(),
              "reason", reason,
              "removedByRole", actor.role()));
    });
  }

  private RewardResponse change(
      UUID id, String action, StaffUser actor, UnaryOperator<Reward> edit) {
    require(id);
    tx.executeWithoutResult(status -> {
      Reward current = rewards.findByIdForUpdate(id).orElseThrow(() -> notFound(id));
      Reward edited = edit.apply(current);
      Map<String, Object> changes = changes(current, edited);
      if (changes.isEmpty()) {
        return;
      }
      rewards.update(edited.withVersion(rewards.nextVersion()));
      audit.record(actor.id(), action, ENTITY_TYPE, id.toString(), changes);
    });
    return get(id);
  }

  private Reward require(UUID id) {
    return rewards.findById(id).orElseThrow(() -> notFound(id));
  }

  private RewardResponse response(Reward reward) {
    return RewardResponse.of(
        reward, rewards.assignmentsOf(List.of(reward.id())).getOrDefault(reward.id(), List.of()));
  }

  /** Every partner must exist (404) and be active (409). */
  private List<Partner> activeStores(List<UUID> partnerIds) {
    List<Partner> stores = new ArrayList<>();
    for (UUID partnerId : partnerIds) {
      Partner store =
          partners
              .findById(partnerId)
              .orElseThrow(() -> ApiErrors.notFound("There is no partner " + partnerId + "."));
      if (!store.active()) {
        throw ApiErrors.conflict(
            PARTNER_DEACTIVATED, "The store " + store.storeName() + " is deactivated.");
      }
      stores.add(store);
    }
    return stores;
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
