package ro.upb.traveler.admin.staff;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
  static final String PROTECTED_ACCOUNT = "PROTECTED_ACCOUNT";

  private static final Logger log = LoggerFactory.getLogger(StaffAccountService.class);

  private final StaffAccountRepository accounts;
  private final AuditLog audit;
  private final AuthentikClient authentik;
  private final AuthentikProperties authentikProperties;
  private final TravelerSecurityProperties security;
  private final TransactionOperations tx;

  public StaffAccountService(
      StaffAccountRepository accounts,
      AuditLog audit,
      AuthentikClient authentik,
      AuthentikProperties authentikProperties,
      TravelerSecurityProperties security,
      TransactionOperations tx) {
    this.accounts = accounts;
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
    return found.stream()
        .map(account -> StaffAccountResponse.of(account, byUuid.get(account.subject())))
        .toList();
  }

  public StaffAccountResponse get(UUID id) {
    StaffAccount account = load(id);
    return StaffAccountResponse.of(account, nameOf(account));
  }

  public StaffAccountResponse.Created create(CreateStaffInput input, StaffUser actor) {
    String email = input.email().trim().toLowerCase(Locale.ROOT);
    String name = input.name().trim();
    String role = input.role();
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
      throw taken.get().isProtected() ? protectedAccount() : emailTaken();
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
            StaffAccount inserted = accounts.insert(issuer, user.uuid(), email, role);
            audit.record(
                actor.id(),
                "staff.create",
                ENTITY_TYPE,
                inserted.id().toString(),
                details("email", email, "role", role));
            return inserted;
          });
      return new StaffAccountResponse.Created(
          StaffAccountResponse.of(created, user.name()), setupLink);
    } catch (RuntimeException e) {
      discard(user);
      if (e instanceof DuplicateKeyException) {
        throw emailTaken();
      }
      throw e;
    }
  }

  public StaffAccountResponse changeRole(UUID id, String role, StaffUser actor) {
    StaffAccount account = load(id);
    if (account.id().equals(actor.id())) {
      throw selfChange("You cannot change your own role.");
    }
    requireActive(account);
    if (account.role().equals(role)) {
      return StaffAccountResponse.of(account, nameOf(account));
    }
    AuthentikUser user = requireUser(account);
    guard(user);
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
        accounts.updateRole(id, role);
        audit.record(
            actor.id(),
            "staff.role",
            ENTITY_TYPE,
            id.toString(),
            details("from", account.role(), "to", role));
      });
    } catch (RuntimeException e) {
      if (move) {
        undoGroupMove(user, from, to);
      }
      throw e;
    }
    return StaffAccountResponse.of(account.withRole(role), user.name());
  }

  public StaffAccountResponse changeStatus(UUID id, String status, StaffUser actor) {
    StaffAccount account = load(id);
    boolean activate = StaffAccount.ACTIVE.equals(status);
    if (!activate && account.id().equals(actor.id())) {
      throw selfChange("You cannot deactivate your own account.");
    }
    if (account.status().equals(status)) {
      return StaffAccountResponse.of(account, nameOf(account));
    }
    Optional<AuthentikUser> found = authentik.findByUuid(account.subject());
    if (found.isEmpty() && activate) {
      throw new AuthentikException("The account does not exist in the identity provider");
    }
    found.ifPresent(StaffAccountService::guard);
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
    return StaffAccountResponse.of(
        account.withStatus(status), found.map(AuthentikUser::name).orElse(null));
  }

  /** A new one-time link, for a lost password or a lost second factor. Returned once. */
  public String newSetupLink(UUID id, StaffUser actor) {
    StaffAccount account = load(id);
    requireActive(account);
    AuthentikUser user = requireUser(account);
    guard(user);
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
    } catch (AuthentikException e) {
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

  private String groupOf(String role) {
    return StaffUser.PARTNER.equals(role)
        ? authentikProperties.partnerGroupName()
        : authentikProperties.adminGroupName();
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

  /**
   * authentik cannot limit the service account to staff users, so the backend refuses to change a
   * superuser (akadmin) or a service account, whatever staff_users says.
   */
  private static void guard(AuthentikUser user) {
    if (user.isProtected()) {
      throw protectedAccount();
    }
  }

  private static RuntimeException protectedAccount() {
    return ApiErrors.conflict(
        PROTECTED_ACCOUNT,
        "This account belongs to the identity provider and cannot be changed here.");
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
