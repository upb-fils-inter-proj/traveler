package ro.upb.traveler.admin.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.authentik.AuthentikProperties;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.security.TravelerSecurityProperties;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;

class StaffAccountServiceTest {

  private static final String ISSUER = "https://auth.test/application/o/traveler-admin/";
  private static final String ADMINS = "traveler-administrators";
  private static final String PARTNERS = "traveler-partners";
  private static final String PARTNER_ADMINS = "traveler-partner-admins";
  private static final UUID STORE = UUID.randomUUID();
  private static final UUID OTHER_STORE = UUID.randomUUID();

  private final InMemoryRewardStore stores = new InMemoryRewardStore();
  private final InMemoryStaffAccountRepository accounts = new InMemoryStaffAccountRepository();
  private final InMemoryAuditLog audit = new InMemoryAuditLog();
  private final FakeAuthentikClient authentik = new FakeAuthentikClient();
  private final StaffUser actor =
      new StaffUser(UUID.randomUUID(), "root@example.ro", StaffUser.TRAVELER_ADMIN);
  private StaffAccountService service;

  @BeforeEach
  void setUp() {
    stores.addPartner(STORE, "Cafe Central");
    stores.addPartner(OTHER_STORE, "Cafe Other");
    service = serviceWithIssuer(ISSUER);
  }

  private StaffAccountService serviceWithIssuer(String issuer) {
    return new StaffAccountService(
        accounts,
        stores.partnerRepository,
        audit,
        authentik,
        new AuthentikProperties(null, null, null, null, null, null, null),
        new TravelerSecurityProperties(issuer, null, null),
        TransactionOperations.withoutTransaction());
  }

  private StaffAccount existing(String email, String role, String status) {
    String group =
        switch (role) {
          case "partner" -> PARTNERS;
          case "partner_admin" -> PARTNER_ADMINS;
          default -> ADMINS;
        };
    AuthentikUser user = authentik.seed(email, "Name of " + email, group);
    return accounts.add(ISSUER, user.uuid(), email, role, status, storeOf(role));
  }

  /** The store a role needs: the partner roles belong to one, the others to none. */
  private static UUID storeOf(String role) {
    return StaffUser.isPartnerRole(role) ? STORE : null;
  }

  private static CreateStaffInput input(String email, String role) {
    return new CreateStaffInput(email, "Ana Popescu", role, storeOf(role));
  }

  private static ErrorResponseException error(Throwable t) {
    return (ErrorResponseException) t;
  }

  private static Object code(Throwable t) {
    return error(t).getBody().getProperties().get("code");
  }

  @Test
  void createMakesTheUserTheGroupMembershipTheRowTheAuditAndTheLink() {
    StaffAccountResponse.Created created =
        service.create(input("  Ana@Example.RO ", "city_admin"), actor);

    StaffAccountResponse account = created.account();
    assertThat(account.email()).isEqualTo("ana@example.ro");
    assertThat(account.name()).isEqualTo("Ana Popescu");
    assertThat(account.role()).isEqualTo("city_admin");
    assertThat(account.status()).isEqualTo("active");
    assertThat(account.twoFactorRequired()).isTrue();
    assertThat(created.setupLink()).startsWith("https://auth.test/if/flow/recovery/");

    StaffAccount row = accounts.findById(account.id()).orElseThrow();
    AuthentikUser user = authentik.user(row.subject()).orElseThrow();
    assertThat(row.issuer()).isEqualTo(ISSUER);
    assertThat(user.username()).isEqualTo("ana@example.ro");
    assertThat(authentik.groupsOf(user.pk())).containsExactly(ADMINS);

    assertThat(audit.entries()).hasSize(1);
    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("staff.create");
    assertThat(entry.entityType()).isEqualTo("staff_user");
    assertThat(entry.entityId()).isEqualTo(account.id().toString());
    assertThat(entry.actorStaffId()).isEqualTo(actor.id());
    assertThat(entry.details())
        .containsEntry("email", "ana@example.ro")
        .containsEntry("role", "city_admin");
    assertThat(entry.details().toString()).doesNotContain("flow_token");
  }

  @Test
  void aPartnerGoesToThePartnerGroupAndNeedsNoSecondFactor() {
    StaffAccountResponse account =
        service.create(input("shop@example.ro", "partner"), actor).account();

    int pk =
        authentik.user(accounts.findById(account.id()).orElseThrow().subject()).orElseThrow().pk();
    assertThat(authentik.groupsOf(pk)).containsExactly(PARTNERS);
    assertThat(account.twoFactorRequired()).isFalse();
  }

  @Test
  void aFailedInsertDeactivatesTheNewAuthentikUserAndReturnsTheError() {
    accounts.failWrites(true);

    assertThatThrownBy(() -> service.create(input("ana@example.ro", "partner"), actor))
        .hasMessageContaining("database is down");

    assertThat(accounts.size()).isZero();
    assertThat(audit.entries()).isEmpty();
    assertThat(authentik.changes()).contains("setActive 100 false");
  }

  @Test
  void aFailedRecoveryLinkLeavesNoStaffRow() {
    authentik.failOn("createRecoveryLink");

    assertThatThrownBy(() -> service.create(input("ana@example.ro", "partner"), actor))
        .isInstanceOf(AuthentikException.class);

    assertThat(accounts.size()).isZero();
    assertThat(audit.entries()).isEmpty();
    assertThat(authentik.changes()).contains("setActive 100 false");
  }

  @Test
  void anEmailInStaffUsersIsTaken() {
    existing("ana@example.ro", "partner", "deactivated");

    assertThatThrownBy(() -> service.create(input("ANA@example.ro", "partner"), actor))
        .satisfies(e -> {
          assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(code(e)).isEqualTo("EMAIL_TAKEN");
        });
    assertThat(authentik.changes()).isEmpty();
  }

  @Test
  void anEmailInAuthentikIsTakenAndNothingIsWritten() {
    authentik.seed("ana@example.ro", "Ana", ADMINS);

    assertThatThrownBy(() -> service.create(input("ana@example.ro", "partner"), actor))
        .satisfies(e -> assertThat(code(e)).isEqualTo("EMAIL_TAKEN"));

    assertThat(accounts.size()).isZero();
    assertThat(audit.entries()).isEmpty();
    assertThat(authentik.userCount()).isEqualTo(1);
  }

  @Test
  void whenAuthentikIsDownNothingIsWritten() {
    authentik.setDown(true);

    assertThatThrownBy(() -> service.create(input("ana@example.ro", "partner"), actor))
        .isInstanceOf(AuthentikException.class);

    assertThat(accounts.size()).isZero();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aRoleChangeMovesTheUserBetweenTheGroupsAndIsAudited() {
    StaffAccount partner = existing("shop@example.ro", "partner", "active");
    int pk = authentik.user(partner.subject()).orElseThrow().pk();

    StaffAccountResponse changed =
        service.changeRole(partner.id(), "city_admin", storeOf("city_admin"), actor);

    assertThat(changed.role()).isEqualTo("city_admin");
    assertThat(changed.twoFactorRequired()).isTrue();
    assertThat(accounts.findById(partner.id()).orElseThrow().role()).isEqualTo("city_admin");
    assertThat(authentik.groupsOf(pk)).containsExactly(ADMINS);
    assertThat(audit.last().action()).isEqualTo("staff.role");
    assertThat(audit.last().details())
        .containsEntry("from", "partner")
        .containsEntry("to", "city_admin");
  }

  @Test
  void aRoleChangeBetweenTheTwoAdministratorRolesKeepsTheGroup() {
    StaffAccount admin = existing("c@example.ro", "city_admin", "active");

    service.changeRole(admin.id(), "traveler_admin", storeOf("traveler_admin"), actor);

    assertThat(authentik.changes()).isEmpty();
    assertThat(accounts.findById(admin.id()).orElseThrow().role()).isEqualTo("traveler_admin");
    assertThat(audit.entries()).hasSize(1);
  }

  @Test
  void aFailedRoleWriteRestoresTheGroups() {
    StaffAccount partner = existing("shop@example.ro", "partner", "active");
    int pk = authentik.user(partner.subject()).orElseThrow().pk();
    accounts.failWrites(true);

    assertThatThrownBy(
            () -> service.changeRole(partner.id(), "city_admin", storeOf("city_admin"), actor))
        .hasMessageContaining("database is down");

    assertThat(authentik.groupsOf(pk)).containsExactly(PARTNERS);
    assertThat(accounts.findById(partner.id()).orElseThrow().role()).isEqualTo("partner");
  }

  @Test
  void aDeactivatedAccountKeepsItsRoleAndItsSetupLink() {
    StaffAccount off = existing("off@example.ro", "partner", "deactivated");

    assertThatThrownBy(
            () -> service.changeRole(off.id(), "city_admin", storeOf("city_admin"), actor))
        .satisfies(e -> assertThat(code(e)).isEqualTo("ACCOUNT_DEACTIVATED"));
    assertThatThrownBy(() -> service.newSetupLink(off.id(), actor))
        .satisfies(e -> assertThat(code(e)).isEqualTo("ACCOUNT_DEACTIVATED"));
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void deactivateAndReactivateChangeBothSides() {
    StaffAccount shop = existing("shop@example.ro", "partner", "active");
    AuthentikUser user = authentik.user(shop.subject()).orElseThrow();

    StaffAccountResponse off = service.changeStatus(shop.id(), "deactivated", actor);
    assertThat(off.status()).isEqualTo("deactivated");
    assertThat(accounts.findById(shop.id()).orElseThrow().status()).isEqualTo("deactivated");
    assertThat(authentik.user(shop.subject()).orElseThrow().active()).isFalse();
    assertThat(audit.last().action()).isEqualTo("staff.status");
    assertThat(audit.last().details())
        .containsEntry("from", "active")
        .containsEntry("to", "deactivated");

    StaffAccountResponse on = service.changeStatus(shop.id(), "active", actor);
    assertThat(on.status()).isEqualTo("active");
    assertThat(authentik.user(shop.subject()).orElseThrow().active()).isTrue();
    assertThat(authentik.changes())
        .containsExactly("setActive " + user.pk() + " false", "setActive " + user.pk() + " true");
    assertThat(audit.entries()).hasSize(2);
  }

  @Test
  void aFailedStatusWriteReactivatesTheAuthentikUser() {
    StaffAccount shop = existing("shop@example.ro", "partner", "active");
    accounts.failWrites(true);

    assertThatThrownBy(() -> service.changeStatus(shop.id(), "deactivated", actor))
        .hasMessageContaining("database is down");

    assertThat(authentik.user(shop.subject()).orElseThrow().active()).isTrue();
  }

  @Test
  void aStaffMemberAuthentikNoLongerKnowsCanStillBeDeactivated() {
    StaffAccount ghost = accounts.add(ISSUER, "gone", "ghost@example.ro", "partner", "active");

    assertThat(service.changeStatus(ghost.id(), "deactivated", actor).name()).isNull();
    assertThat(accounts.findById(ghost.id()).orElseThrow().status()).isEqualTo("deactivated");
  }

  @Test
  void nobodyChangesTheirOwnRoleOrDeactivatesThemselves() {
    StaffAccount self = existing("root@example.ro", "traveler_admin", "active");
    StaffUser me = new StaffUser(self.id(), self.email(), self.role());

    assertThatThrownBy(() -> service.changeRole(self.id(), "partner", storeOf("partner"), me))
        .satisfies(e -> {
          assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
          assertThat(code(e)).isEqualTo("SELF_CHANGE");
        });
    assertThatThrownBy(() -> service.changeStatus(self.id(), "deactivated", me))
        .satisfies(e -> assertThat(code(e)).isEqualTo("SELF_CHANGE"));

    assertThat(audit.entries()).isEmpty();
    assertThat(authentik.changes()).isEmpty();
  }

  @Test
  void aSetupLinkIsNewEveryTimeAndOnlyTheAuditRowIsKept() {
    StaffAccount shop = existing("shop@example.ro", "partner", "active");

    String link = service.newSetupLink(shop.id(), actor);

    assertThat(link).startsWith("https://auth.test/if/flow/recovery/");
    assertThat(audit.last().action()).isEqualTo("staff.setup-link");
    assertThat(audit.last().details()).isEmpty();
  }

  /** A staff row whose authentik user is a superuser or service account. */
  private StaffAccount protectedStaff(boolean superuser, String type) {
    AuthentikUser user = authentik.seedProtected("akadmin@example.ro", superuser, type);
    return accounts.add(ISSUER, user.uuid(), "akadmin@example.ro", "city_admin", "active");
  }

  @Test
  void aSuperuserOrServiceAccountIsNeverChanged() {
    for (StaffAccount target :
        new StaffAccount[] {
          protectedStaff(true, "internal"), protectedStaff(false, "service_account")
        }) {
      assertThatThrownBy(
              () -> service.changeRole(target.id(), "partner", storeOf("partner"), actor))
          .satisfies(e -> assertThat(code(e)).isEqualTo("PROTECTED_ACCOUNT"));
      assertThatThrownBy(() -> service.changeStatus(target.id(), "deactivated", actor))
          .satisfies(e -> assertThat(code(e)).isEqualTo("PROTECTED_ACCOUNT"));
      assertThatThrownBy(() -> service.newSetupLink(target.id(), actor))
          .satisfies(e -> {
            assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(code(e)).isEqualTo("PROTECTED_ACCOUNT");
          });
      assertThat(accounts.findById(target.id()).orElseThrow().role()).isEqualTo("city_admin");
    }
    assertThat(authentik.changes()).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void anEmailOfASuperuserOrServiceAccountInAuthentikIsProtectedNotTaken() {
    authentik.seedProtected("akadmin@example.ro", true, "internal");
    authentik.seedProtected("bot@example.ro", false, "internal_service_account");

    for (String email : new String[] {"akadmin@example.ro", "bot@example.ro"}) {
      assertThatThrownBy(() -> service.create(input(email, "partner"), actor))
          .satisfies(e -> assertThat(code(e)).isEqualTo("PROTECTED_ACCOUNT"));
    }
    assertThat(accounts.size()).isZero();
    assertThat(authentik.changes()).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  /**
   * A staff row whose authentik user lives outside the staff path (akadmin, a tourist, an admin).
   */
  private StaffAccount staffRowOfUserIn(String email, String path) {
    AuthentikUser user = authentik.seedInPath(email, path);
    return accounts.add(ISSUER, user.uuid(), email, "city_admin", "active");
  }

  @Test
  void aUserOutsideTheStaffPathIsNeverChangedWhateverStaffUsersSays() {
    for (String path : new String[] {"users", "goauthentik.io/service-accounts", "users/other"}) {
      StaffAccount target = staffRowOfUserIn("who" + path.length() + "@example.ro", path);

      assertThatThrownBy(
              () -> service.changeRole(target.id(), "partner", storeOf("partner"), actor))
          .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_A_STAFF_ACCOUNT"));
      assertThatThrownBy(() -> service.changeStatus(target.id(), "deactivated", actor))
          .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_A_STAFF_ACCOUNT"));
      assertThatThrownBy(() -> service.newSetupLink(target.id(), actor))
          .satisfies(e -> {
            assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(code(e)).isEqualTo("NOT_A_STAFF_ACCOUNT");
          });
      assertThat(accounts.findById(target.id()).orElseThrow().role()).isEqualTo("city_admin");
    }
    assertThat(authentik.changes()).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aSuperuserOutsideTheStaffPathIsProtected() {
    AuthentikUser root = authentik.seedProtected("akadmin@example.ro", true, "internal", "users");
    StaffAccount target =
        accounts.add(ISSUER, root.uuid(), "akadmin@example.ro", "city_admin", "active");

    assertThatThrownBy(() -> service.changeStatus(target.id(), "deactivated", actor))
        .satisfies(e -> assertThat(code(e)).isEqualTo("PROTECTED_ACCOUNT"));
    assertThat(authentik.changes()).isEmpty();
  }

  @Test
  void anEmailOfAUserOutsideTheStaffPathIsRefusedAndNotMerged() {
    authentik.seedInPath("tourist@example.ro", "users");
    authentik.seedInPath("boss@example.ro", "users/admins");

    for (String email : new String[] {"tourist@example.ro", "boss@example.ro"}) {
      assertThatThrownBy(() -> service.create(input(email, "city_admin"), actor))
          .satisfies(e -> {
            assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(code(e)).isEqualTo("NOT_A_STAFF_ACCOUNT");
          });
    }
    assertThat(accounts.size()).isZero();
    assertThat(authentik.changes()).isEmpty();
    assertThat(authentik.userCount()).isEqualTo(2);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aStaffAccountWhoseUserLeftTheStaffPathIsShownWithoutAName() {
    StaffAccount target = staffRowOfUserIn("moved@example.ro", "users");

    assertThat(service.get(target.id()).name()).isNull();
  }

  @Test
  void anUnknownAccountIsNotFound() {
    assertThatThrownBy(() -> service.get(UUID.randomUUID()))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void theListCarriesTheNamesFromAuthentikAndSurvivesItsAbsence() {
    existing("b@example.ro", "partner", "active");
    existing("a@example.ro", "city_admin", "active");
    existing("c@example.ro", "partner", "deactivated");

    assertThat(service.list(false))
        .extracting(StaffAccountResponse::email, StaffAccountResponse::name)
        .containsExactly(
            tuple("a@example.ro", "Name of a@example.ro"),
            tuple("b@example.ro", "Name of b@example.ro"));
    assertThat(service.list(true)).hasSize(3);

    authentik.setDown(true);
    assertThat(service.list(true)).hasSize(3).allMatch(a -> a.name() == null);
    assertThat(service.get(accounts.findAll(true).get(0).id()).name()).isNull();
  }

  // ---- partner roles and stores (US-15) ----

  private int pkOf(StaffAccountResponse account) {
    return authentik
        .user(accounts.findById(account.id()).orElseThrow().subject())
        .orElseThrow()
        .pk();
  }

  @Test
  void eachRoleGoesToExactlyOneGroupAndOnlyPlainPartnersNeedNoSecondFactor() {
    assertGroupAndSecondFactor("p@example.ro", "partner", PARTNERS, false);
    assertGroupAndSecondFactor("pa@example.ro", "partner_admin", PARTNER_ADMINS, true);
    assertGroupAndSecondFactor("c@example.ro", "city_admin", ADMINS, true);
    assertGroupAndSecondFactor("t@example.ro", "traveler_admin", ADMINS, true);
  }

  private void assertGroupAndSecondFactor(
      String email, String role, String group, boolean twoFactor) {
    StaffAccountResponse account = service.create(input(email, role), actor).account();

    assertThat(authentik.groupsOf(pkOf(account))).containsExactly(group);
    assertThat(account.twoFactorRequired()).as(role).isEqualTo(twoFactor);
    assertThat(account.partnerId()).isEqualTo(storeOf(role));
  }

  @Test
  void aStoreCanHaveSeveralAccountsOfBothPartnerRoles() {
    service.create(input("one@example.ro", "partner_admin"), actor);
    service.create(input("two@example.ro", "partner_admin"), actor);
    StaffAccountResponse third =
        service.create(input("three@example.ro", "partner"), actor).account();

    assertThat(accounts.findByPartner(STORE)).hasSize(3);
    assertThat(third.storeName()).isEqualTo("Cafe Central");
    assertThat(audit.entries())
        .allSatisfy(e -> assertThat(e.details()).containsEntry("partnerId", STORE.toString()));
  }

  @Test
  void aPartnerRoleNeedsAnExistingActiveStoreAndOtherRolesHaveNone() {
    assertThatThrownBy(() ->
            service.create(
                new CreateStaffInput("a@example.ro", "Ana", "partner_admin", null), actor))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThatThrownBy(() ->
            service.create(
                new CreateStaffInput("a@example.ro", "Ana", "partner", UUID.randomUUID()), actor))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() ->
            service.create(new CreateStaffInput("a@example.ro", "Ana", "city_admin", STORE), actor))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    stores.partnerRepository.updateStatus(OTHER_STORE, "deactivated");
    assertThatThrownBy(() ->
            service.create(
                new CreateStaffInput("a@example.ro", "Ana", "partner", OTHER_STORE), actor))
        .satisfies(e -> assertThat(code(e)).isEqualTo("STORE_DEACTIVATED"));

    // Nothing was written anywhere.
    assertThat(accounts.size()).isZero();
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void aRoleChangeBetweenThePartnerRolesKeepsTheStoreAndMovesTheGroup() {
    StaffAccount partner = existing("shop@example.ro", "partner", "active");
    int pk = authentik.user(partner.subject()).orElseThrow().pk();

    StaffAccountResponse promoted = service.changeRole(partner.id(), "partner_admin", null, actor);

    assertThat(promoted.partnerId()).isEqualTo(STORE);
    assertThat(promoted.twoFactorRequired()).isTrue();
    assertThat(authentik.groupsOf(pk)).containsExactly(PARTNER_ADMINS);
    assertThat(accounts.findById(partner.id()).orElseThrow().partnerId()).isEqualTo(STORE);

    StaffAccountResponse back = service.changeRole(partner.id(), "partner", null, actor);

    assertThat(back.partnerId()).isEqualTo(STORE);
    assertThat(back.twoFactorRequired()).isFalse();
    assertThat(authentik.groupsOf(pk)).containsExactly(PARTNERS);
  }

  @Test
  void movingToANonPartnerRoleClearsTheStoreAndMovingBackNeedsOne() {
    StaffAccount admin = existing("shop@example.ro", "partner_admin", "active");

    StaffAccountResponse cleared = service.changeRole(admin.id(), "city_admin", null, actor);

    assertThat(cleared.partnerId()).isNull();
    assertThat(accounts.findById(admin.id()).orElseThrow().partnerId()).isNull();
    assertThatThrownBy(() -> service.changeRole(admin.id(), "partner", null, actor))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThat(service.changeRole(admin.id(), "partner", OTHER_STORE, actor).partnerId())
        .isEqualTo(OTHER_STORE);
    // A store id for a role without a store is refused.
    assertThatThrownBy(() -> service.changeRole(admin.id(), "city_admin", OTHER_STORE, actor))
        .satisfies(e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void theListShowsTheStoreOfEachPartnerAccount() {
    existing("shop@example.ro", "partner", "active");
    existing("c@example.ro", "city_admin", "active");

    assertThat(service.list(false))
        .extracting(StaffAccountResponse::email, StaffAccountResponse::storeName)
        .containsExactly(tuple("c@example.ro", null), tuple("shop@example.ro", "Cafe Central"));
  }

  @Test
  void aStoreInsertedWithTheAccountFailsTogetherWithIt() {
    stores.failPartnerInserts(true);

    assertThatThrownBy(() ->
            service.create(
                input("ana@example.ro", "partner_admin"),
                actor,
                () ->
                    stores
                        .partnerRepository
                        .insert(
                            "New",
                            "Street",
                            new ro.upb.traveler.admin.attraction.GeoPoint(45, 25),
                            "n@example.ro",
                            null)
                        .id()))
        .hasMessageContaining("database is down");

    assertThat(accounts.size()).isZero();
    assertThat(authentik.changes()).contains("setActive 100 false");
  }

  @Test
  void withoutAnIssuerNoAccountIsCreated() {
    StaffAccountService unconfigured = serviceWithIssuer("");

    assertThatThrownBy(() -> unconfigured.create(input("ana@example.ro", "partner"), actor))
        .satisfies(
            e -> assertThat(error(e).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    assertThat(authentik.userCount()).isZero();
  }
}
