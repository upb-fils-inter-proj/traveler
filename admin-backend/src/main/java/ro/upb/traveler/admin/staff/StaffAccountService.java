package ro.upb.traveler.admin.staff;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;
import ro.upb.traveler.admin.audit.AuditLog;
import ro.upb.traveler.admin.authentik.AuthentikClient;
import ro.upb.traveler.admin.authentik.AuthentikConflictException;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.authentik.AuthentikProperties;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.authentik.NotStaffAccountException;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.security.TravelerSecurityProperties;
import ro.upb.traveler.admin.web.ApiErrors;

/**
 * Staff accounts and their roles. The role and the status live in staff_users; authentik only
 * authenticates, so every change is made in authentik first (nothing is written to the database
 * when authentik fails) and undone there if the database write fails. Each change writes one audit
 * row in the same transaction as the database change. The setup links are never stored or logged.
 */
@Service
// Registered here as well as in SecurityConfig, which only exists in web applications.
@EnableConfigurationProperties(TravelerSecurityProperties.class)
public class StaffAccountService {

  static final String ENTITY_TYPE = "staff_user";
  static final String EMAIL_TAKEN = "EMAIL_TAKEN";
  static final String ACCOUNT_DEACTIVATED = "ACCOUNT_DEACTIVATED";
  static final String SELF_CHANGE = "SELF_CHANGE";
  static final String STORE_DEACTIVATED = "STORE_DEACTIVATED";

  private static final Logger log = LoggerFactory.getLogger(StaffAccountService.class);

  private final StaffAccountRepository accounts;
  private final PartnerRepository partners;
  private final AuditLog audit;
  private final AuthentikClient authentik;
  private final AuthentikProperties authentikProperties;
  private final TravelerSecurityProperties security;
  private final TransactionOperations tx;

  public StaffAccountService(
      StaffAccountRepository accounts,
      PartnerRepository partners,
      AuditLog audit,
      AuthentikClient authentik,
      AuthentikProperties authentikProperties,
      TravelerSecurityProperties security,
      TransactionOperations tx) {
    this.accounts = accounts;
    this.partners = partners;
    this.audit = audit;
    this.authentik = authentik;
    this.authentikProperties = authentikProperties;
    this.security = security;
    this.tx = tx;
  }

  /** Sorted by email. When authentik does not answer, the names are null. */
  public List<StaffAccountResponse> list(boolean includeDeactivated) {
    List<StaffAccount> found = accounts.findAll(includeDeactivated);
    Map<String, String> names = Map.of();
    if (!found.isEmpty()) {
      try {
        names = authentik.namesOfStaff();
      } catch (AuthentikException e) {
        log.warn("The staff list is answered without names: {}", e.getMessage());
      }
    }
    Map<String, String> byUuid = names;
    Map<UUID, String> stores = new java.util.HashMap<>();
    partners.findAll(true).forEach(store -> stores.put(store.id(), store.storeName()));
    return found.stream()
        .map(account ->
            StaffAccountResponse.of(
                account, byUuid.get(account.subject()), stores.get(account.partnerId())))
        .toList();
  }

  public StaffAccountResponse get(UUID id) {
    StaffAccount account = load(id);
    return response(account, nameOf(account));
  }

  public StaffAccountResponse.Created create(CreateStaffInput input, StaffUser actor) {
    return create(input, actor, null);
  }

  /**
   * Creates the account. For a partner role the store is {@code input.partnerId()}, or, when the
   * input has none, the store that {@code newStore} inserts: it runs in the same transaction as the
   * account row, so a failure leaves neither (this is how a store is onboarded with its first
   * partner admin).
   */
  public StaffAccountResponse.Created create(
      CreateStaffInput input, StaffUser actor, Supplier<UUID> newStore) {
    String email = input.email().trim().toLowerCase(Locale.ROOT);
    String name = input.name().trim();
    String role = input.role();
    UUID requestedStore = newStore == null ? checkStore(role, input.partnerId(), null) : null;
    String issuer = security.issuer();
    if (!StringUtils.hasText(issuer)) {
      throw ApiErrors.of(
          HttpStatus.SERVICE_UNAVAILABLE, "Staff accounts are not configured on this server.");
    }
    if (accounts.existsByEmail(email)) {
      throw emailTaken();
    }
    Optional<AuthentikUser> taken = authentik.findByEmailOrUsername(email);
    if (taken.isPresent()) {
      throw emailTaken();
    }

    AuthentikUser user;
    try {
      user = authentik.createUser(email, name);
    } catch (AuthentikConflictException e) {
      throw emailTaken();
    }
    try {
      authentik.addToGroup(user.pk(), groupOf(role));
      // Made before the insert, so that a failure here leaves nothing behind.
      String setupLink = authentik.createRecoveryLink(user.pk());
      StaffAccount created =
          tx.execute(status -> {
            UUID partnerId = newStore == null ? requestedStore : newStore.get();
            StaffAccount inserted = accounts.insert(issuer, user.uuid(), email, role, partnerId);
            Map<String, Object> details = details("email", email, "role", role);
            if (partnerId != null) {
              details.put("partnerId", partnerId.toString());
            }
            audit.record(
                actor.id(), "staff.create", ENTITY_TYPE, inserted.id().toString(), details);
            return inserted;
          });
      return new StaffAccountResponse.Created(response(created, user.name()), setupLink);
    } catch (RuntimeException e) {
      discard(user);
      if (e instanceof DuplicateKeyException) {
        throw emailTaken();
      }
      throw e;
    }
  }

  /**
   * Changes the role. Between the two partner roles the store is kept; a move to a role without a
   * store clears it; a move to a partner role from another role needs {@code partnerId}.
   */
  public StaffAccountResponse changeRole(UUID id, String role, UUID partnerId, StaffUser actor) {
    StaffAccount account = load(id);
    if (account.id().equals(actor.id())) {
      throw selfChange("You cannot change your own role.");
    }
    requireActive(account);
    UUID newStore = checkStore(role, partnerId, account.partnerId());
    if (account.role().equals(role) && Objects.equals(account.partnerId(), newStore)) {
      return response(account, nameOf(account));
    }
    AuthentikUser user = requireUser(account);
    String from = groupOf(account.role());
    String to = groupOf(role);
    boolean move = !from.equals(to);
    try {
      if (move) {
        // Added before it is removed, so the user is never without a group.
        authentik.addToGroup(user.pk(), to);
        authentik.removeFromGroup(user.pk(), from);
      }
      tx.executeWithoutResult(status -> {
        accounts.updateRole(id, role, newStore);
        Map<String, Object> details = details("from", account.role(), "to", role);
        if (!Objects.equals(account.partnerId(), newStore)) {
          details.put(
              "partnerIdFrom", account.partnerId() == null ? null : account.partnerId().toString());
          details.put("partnerIdTo", newStore == null ? null : newStore.toString());
        }
        audit.record(actor.id(), "staff.role", ENTITY_TYPE, id.toString(), details);
      });
    } catch (RuntimeException e) {
      if (move) {
        undoGroupMove(user, from, to);
      }
      throw e;
    }
    return response(account.withRole(role, newStore), user.name());
  }

  public StaffAccountResponse changeStatus(UUID id, String status, StaffUser actor) {
    StaffAccount account = load(id);
    boolean activate = StaffAccount.ACTIVE.equals(status);
    if (!activate && account.id().equals(actor.id())) {
      throw selfChange("You cannot deactivate your own account.");
    }
    if (account.status().equals(status)) {
      return response(account, nameOf(account));
    }
    Optional<AuthentikUser> found = authentik.findByUuid(account.subject());
    if (found.isEmpty() && activate) {
      throw new AuthentikException("The account does not exist in the identity provider");
    }
    // A staff member that authentik no longer knows cannot sign in; it can still be deactivated.
    found.ifPresent(user -> authentik.setActive(user.pk(), activate));
    try {
      tx.executeWithoutResult(s -> {
        accounts.updateStatus(id, status);
        audit.record(
            actor.id(),
            "staff.status",
            ENTITY_TYPE,
            id.toString(),
            details("from", account.status(), "to", status));
      });
    } catch (RuntimeException e) {
      found.ifPresent(user -> restoreActive(user, !activate));
      throw e;
    }
    return response(account.withStatus(status), found.map(AuthentikUser::name).orElse(null));
  }

  /** A new one-time link, for a lost password or a lost second factor. Returned once. */
  public String newSetupLink(UUID id, StaffUser actor) {
    StaffAccount account = load(id);
    requireActive(account);
    AuthentikUser user = requireUser(account);
    String link = authentik.createRecoveryLink(user.pk());
    tx.executeWithoutResult(
        s -> audit.record(actor.id(), "staff.setup-link", ENTITY_TYPE, id.toString(), Map.of()));
    return link;
  }

  private StaffAccount load(UUID id) {
    return accounts
        .findById(id)
        .orElseThrow(() -> ApiErrors.notFound("There is no staff account " + id + "."));
  }

  /** The name in authentik; null when the user is missing or authentik does not answer. */
  private String nameOf(StaffAccount account) {
    try {
      return authentik.findByUuid(account.subject()).map(AuthentikUser::name).orElse(null);
    } catch (AuthentikException | NotStaffAccountException e) {
      log.warn("The staff account is answered without a name: {}", e.getMessage());
      return null;
    }
  }

  private AuthentikUser requireUser(StaffAccount account) {
    return authentik
        .findByUuid(account.subject())
        .orElseThrow(
            () -> new AuthentikException("The account does not exist in the identity provider"));
  }

  /** The one authentik group of a role: it decides who is asked for a second factor. */
  private String groupOf(String role) {
    return switch (role) {
      case StaffUser.PARTNER -> authentikProperties.partnerGroupName();
      case StaffUser.PARTNER_ADMIN -> authentikProperties.partnerAdminGroupName();
      default -> authentikProperties.adminGroupName();
    };
  }

  /**
   * The store an account of this role has: required for the partner roles (the requested one, else
   * {@code current}), and none for the others. The store must exist and be active.
   */
  private UUID checkStore(String role, UUID requested, UUID current) {
    if (!StaffUser.isPartnerRole(role)) {
      if (requested != null) {
        throw ApiErrors.invalid("partnerId", "must be empty for this role");
      }
      return null;
    }
    UUID wanted = requested != null ? requested : current;
    if (wanted == null) {
      throw ApiErrors.invalid("partnerId", "is required for this role");
    }
    Partner store =
        partners
            .findById(wanted)
            .orElseThrow(() -> ApiErrors.notFound("There is no partner " + wanted + "."));
    if (!store.active() && !wanted.equals(current)) {
      throw ApiErrors.conflict(
          STORE_DEACTIVATED, "The store " + store.storeName() + " is deactivated.");
    }
    return wanted;
  }

  private StaffAccountResponse response(StaffAccount account, String name) {
    String store =
        account.partnerId() == null
            ? null
            : partners.findById(account.partnerId()).map(Partner::storeName).orElse(null);
    return StaffAccountResponse.of(account, name, store);
  }

  /** A user created in authentik whose account could not be completed must not stay usable. */
  private void discard(AuthentikUser user) {
    try {
      authentik.setActive(user.pk(), false);
    } catch (AuthentikException e) {
      log.error(
          "The authentik user {} could not be deactivated after a failed account creation",
          user.uuid());
    }
  }

  private void undoGroupMove(AuthentikUser user, String from, String to) {
    try {
      authentik.removeFromGroup(user.pk(), to);
      authentik.addToGroup(user.pk(), from);
    } catch (AuthentikException e) {
      log.error("The groups of the authentik user {} could not be restored", user.uuid());
    }
  }

  private void restoreActive(AuthentikUser user, boolean active) {
    try {
      authentik.setActive(user.pk(), active);
    } catch (AuthentikException e) {
      log.error("The authentik user {} could not be restored", user.uuid());
    }
  }

  private static void requireActive(StaffAccount account) {
    if (!account.active()) {
      throw ApiErrors.conflict(ACCOUNT_DEACTIVATED, "The account is deactivated.");
    }
  }

  private static RuntimeException emailTaken() {
    return ApiErrors.conflict(EMAIL_TAKEN, "A staff account with this email already exists.");
  }

  private static RuntimeException selfChange(String detail) {
    return ApiErrors.conflict(SELF_CHANGE, detail);
  }

  private static Map<String, Object> details(Object... pairs) {
    Map<String, Object> details = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      details.put((String) pairs[i], pairs[i + 1]);
    }
    return details;
  }
}
