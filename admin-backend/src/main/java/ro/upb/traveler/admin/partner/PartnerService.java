package ro.upb.traveler.admin.partner;

import java.text.Collator;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.attraction.GeoPoint;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.reward.RewardRepository;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.staff.CreateStaffInput;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.staff.StaffAccountRepository;
import ro.upb.traveler.admin.staff.StaffAccountResponse;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * Partner stores. Onboarding creates the partner staff account through the staff service and the
 * store in one flow; if the store cannot be saved, the account created for it is deactivated again.
 * Changing a store gives every reward that is active at it a new version, so the tourist backend
 * sees the change.
 */
@Service
public class PartnerService {

  static final String ENTITY_TYPE = "partner";
  static final String NOT_A_PARTNER = "NOT_A_PARTNER";
  static final String STORE_EXISTS = "STORE_EXISTS";
  static final String ACCOUNT_DEACTIVATED = "ACCOUNT_DEACTIVATED";

  private static final Logger log = LoggerFactory.getLogger(PartnerService.class);

  private final PartnerRepository partners;
  private final RewardRepository rewards;
  private final StaffAccountRepository accounts;
  private final StaffAccountService staffAccounts;
  private final AuditLog audit;
  private final TransactionOperations tx;

  public PartnerService(
      PartnerRepository partners,
      RewardRepository rewards,
      StaffAccountRepository accounts,
      StaffAccountService staffAccounts,
      AuditLog audit,
      TransactionOperations tx) {
    this.partners = partners;
    this.rewards = rewards;
    this.accounts = accounts;
    this.staffAccounts = staffAccounts;
    this.audit = audit;
    this.tx = tx;
  }

  /** Sorted by store name. */
  public List<PartnerResponse> list(boolean includeDeactivated) {
    Collator romanian = Collator.getInstance(Locale.forLanguageTag("ro"));
    Map<UUID, String> emails =
        accounts.findAll(true).stream()
            .collect(Collectors.toMap(StaffAccount::id, StaffAccount::email, (a, b) -> a));
    return partners.findAll(includeDeactivated).stream()
        .sorted(Comparator.comparing(Partner::storeName, romanian).thenComparing(Partner::id))
        .map(p -> PartnerResponse.of(p, emails.get(p.staffUserId())))
        .toList();
  }

  public PartnerResponse get(UUID id) {
    return response(require(id));
  }

  /** The store of the signed-in partner; 404 {@code NO_STORE} when the account has none. */
  public PartnerResponse myStore(StaffUser actor) {
    return response(requireStore(partners, actor));
  }

  /**
   * The store of a partner account, found by the account and never by an id from a request. Every
   * endpoint of /admin/my-store gets its store here; {@code NO_STORE} is a 404 for the store and
   * reward endpoints.
   */
  public static Partner requireStore(PartnerRepository partners, StaffUser actor) {
    return findStore(partners, actor)
        .orElseThrow(() ->
            ApiErrors.notFound(
                "NO_STORE", "Your account has no store yet. Ask Traveler Administration."));
  }

  /** The store of a partner account, or empty when Traveler Administration has not made one. */
  public static Optional<Partner> findStore(PartnerRepository partners, StaffUser actor) {
    return partners.findByStaffUserId(actor.id());
  }

  public PartnerResponse.Onboarded onboard(PartnerOnboardingInput input, StaffUser actor) {
    boolean newAccount = input.newAccount() != null;
    if (newAccount == (input.staffUserId() != null)) {
      throw ApiErrors.invalid("newAccount", "provide exactly one of newAccount and staffUserId");
    }
    return newAccount ? onboardWithNewAccount(input, actor) : attach(input, actor);
  }

  private PartnerResponse.Onboarded onboardWithNewAccount(
      PartnerOnboardingInput input, StaffUser actor) {
    String email = input.newAccount().email().trim();
    StaffAccountResponse.Created created =
        staffAccounts.create(
            new CreateStaffInput(email, input.newAccount().name(), StaffUser.PARTNER), actor);
    UUID accountId = created.account().id();
    try {
      Partner store =
          insertStore(
              input,
              accountId,
              orDefault(input.contactEmail(), created.account().email()),
              actor,
              true);
      return new PartnerResponse.Onboarded(
          PartnerResponse.of(store, created.account().email()), created.setupLink());
    } catch (RuntimeException e) {
      deactivateAgain(accountId, actor);
      throw e;
    }
  }

  private PartnerResponse.Onboarded attach(PartnerOnboardingInput input, StaffUser actor) {
    StaffAccount account =
        accounts
            .findById(input.staffUserId())
            .orElseThrow(
                () -> ApiErrors.notFound("There is no staff account " + input.staffUserId() + "."));
    if (!StaffUser.PARTNER.equals(account.role())) {
      throw ApiErrors.conflict(NOT_A_PARTNER, "The staff account does not have the partner role.");
    }
    if (!account.active()) {
      throw ApiErrors.conflict(ACCOUNT_DEACTIVATED, "The account is deactivated.");
    }
    if (partners.findByStaffUserId(account.id()).isPresent()) {
      throw storeExists();
    }
    Partner store =
        insertStore(
            input, account.id(), orDefault(input.contactEmail(), account.email()), actor, false);
    return new PartnerResponse.Onboarded(PartnerResponse.of(store, account.email()), null);
  }

  private Partner insertStore(
      PartnerOnboardingInput input,
      UUID staffUserId,
      String contactEmail,
      StaffUser actor,
      boolean accountCreated) {
    try {
      return tx.execute(status -> {
        Partner store =
            partners.insert(
                staffUserId,
                input.storeName().trim(),
                input.address().trim(),
                point(input.location()),
                contactEmail,
                actor.id());
        audit.record(
            actor.id(),
            "partner.create",
            ENTITY_TYPE,
            store.id().toString(),
            details(
                "storeName", store.storeName(),
                "address", store.address(),
                "staffUserId", staffUserId.toString(),
                "accountCreated", accountCreated));
        return store;
      });
    } catch (DuplicateKeyException e) {
      throw storeExists();
    }
  }

  public PartnerResponse update(UUID id, PartnerInput input, StaffUser actor) {
    require(id);
    tx.executeWithoutResult(status -> {
      Partner current = partners.findById(id).orElseThrow(() -> notFound(id));
      Partner edited =
          new Partner(
              current.id(),
              current.staffUserId(),
              input.storeName().trim(),
              input.address().trim(),
              point(input.location()),
              input.contactEmail().trim(),
              current.status(),
              current.createdAt());
      Map<String, Object> changes = changes(current, edited);
      if (changes.isEmpty()) {
        return;
      }
      partners.update(
          id, edited.storeName(), edited.address(), edited.location(), edited.contactEmail());
      if (changes.keySet().stream().anyMatch(f -> !f.equals("contactEmail"))) {
        touchRewards(id);
      }
      audit.record(actor.id(), "partner.update", ENTITY_TYPE, id.toString(), changes);
    });
    return get(id);
  }

  /** A deactivated store leaves the locations of every reward. */
  public PartnerResponse changeStatus(UUID id, String status, StaffUser actor) {
    require(id);
    tx.executeWithoutResult(s -> {
      Partner current = partners.findById(id).orElseThrow(() -> notFound(id));
      if (current.status().equals(status)) {
        return;
      }
      partners.updateStatus(id, status);
      touchRewards(id);
      audit.record(
          actor.id(),
          "partner.status",
          ENTITY_TYPE,
          id.toString(),
          details("from", current.status(), "to", status));
    });
    return get(id);
  }

  /** The rewards active at the store get one new version. Call it inside the transaction. */
  private void touchRewards(UUID partnerId) {
    rewards.bumpForPartner(partnerId, rewards.nextVersion());
  }

  private void deactivateAgain(UUID accountId, StaffUser actor) {
    try {
      staffAccounts.changeStatus(accountId, StaffAccount.DEACTIVATED, actor);
    } catch (RuntimeException e) {
      log.error(
          "The partner account {} could not be deactivated after a failed onboarding", accountId);
    }
  }

  private Partner require(UUID id) {
    return partners.findById(id).orElseThrow(() -> notFound(id));
  }

  private PartnerResponse response(Partner partner) {
    String email = accounts.findById(partner.staffUserId()).map(StaffAccount::email).orElse(null);
    return PartnerResponse.of(partner, email);
  }

  private static GeoPoint point(ro.upb.traveler.admin.attraction.AttractionInput.Location l) {
    return new GeoPoint(l.lat(), l.lon());
  }

  private static String orDefault(String value, String fallback) {
    return value == null || value.isBlank() ? fallback : value.trim();
  }

  private static RuntimeException storeExists() {
    return ApiErrors.conflict(STORE_EXISTS, "This partner account already has a store.");
  }

  private static RuntimeException notFound(UUID id) {
    return ApiErrors.notFound("No partner with id " + id + ".");
  }

  private static Map<String, Object> fields(Partner p) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("storeName", p.storeName());
    fields.put("address", p.address());
    fields.put("location.lat", p.location().lat());
    fields.put("location.lon", p.location().lon());
    fields.put("contactEmail", p.contactEmail());
    return fields;
  }

  private static Map<String, Object> changes(Partner before, Partner after) {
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
