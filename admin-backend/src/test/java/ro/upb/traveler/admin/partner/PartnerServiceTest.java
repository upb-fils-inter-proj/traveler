package ro.upb.traveler.admin.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.attraction.AttractionInput;
import ro.upb.traveler.admin.authentik.AuthentikProperties;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.reward.Reward;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.security.TravelerSecurityProperties;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.staff.StaffAccountService;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;

class PartnerServiceTest {

  private static final String ISSUER = "https://auth.test/application/o/traveler-admin/";

  private final InMemoryStaffAccountRepository accounts = new InMemoryStaffAccountRepository();
  private final InMemoryAuditLog audit = new InMemoryAuditLog();
  private final FakeAuthentikClient authentik = new FakeAuthentikClient();
  private final InMemoryRewardStore store = new InMemoryRewardStore();
  private final StaffUser actor =
      new StaffUser(UUID.randomUUID(), "root@example.ro", StaffUser.TRAVELER_ADMIN);
  private PartnerService service;

  @BeforeEach
  void setUp() {
    TransactionOperations noTx = TransactionOperations.withoutTransaction();
    StaffAccountService staffAccounts =
        new StaffAccountService(
            accounts,
            audit,
            authentik,
            new AuthentikProperties(null, null, null, null, null, null),
            new TravelerSecurityProperties(ISSUER, null, null),
            noTx);
    service =
        new PartnerService(
            store.partnerRepository, store.rewardRepository, accounts, staffAccounts, audit, noTx);
  }

  private static AttractionInput.Location where() {
    return new AttractionInput.Location(45.64, 25.59);
  }

  private static PartnerOnboardingInput withNewAccount(String email) {
    return new PartnerOnboardingInput(
        "  Cafe Central ",
        "Strada Republicii 1",
        where(),
        null,
        new PartnerOnboardingInput.NewAccount(email, "Maria Ionescu"),
        null);
  }

  private static PartnerOnboardingInput withExisting(UUID staffUserId) {
    return new PartnerOnboardingInput(
        "Cafe Central", "Strada Republicii 1", where(), "store@example.ro", null, staffUserId);
  }

  private StaffAccount staff(String email, String role, String status) {
    AuthentikUser user = authentik.seed(email, "Name", "traveler-partners");
    return accounts.add(ISSUER, user.uuid(), email, role, status);
  }

  private static Object code(Throwable t) {
    return ((ErrorResponseException) t).getBody().getProperties().get("code");
  }

  private static HttpStatus status(Throwable t) {
    return HttpStatus.valueOf(((ErrorResponseException) t).getStatusCode().value());
  }

  @Test
  void onboardingCreatesThePartnerAccountAndTheStoreInOneFlow() {
    PartnerResponse.Onboarded result = service.onboard(withNewAccount("Maria@Example.ro"), actor);

    PartnerResponse partner = result.partner();
    assertThat(partner.storeName()).isEqualTo("Cafe Central");
    assertThat(partner.contactEmail()).isEqualTo("maria@example.ro");
    assertThat(partner.staffEmail()).isEqualTo("maria@example.ro");
    assertThat(partner.status()).isEqualTo("active");
    assertThat(result.setupLink()).startsWith("https://auth.test/if/flow/recovery/");

    StaffAccount account = accounts.findById(partner.staffUserId()).orElseThrow();
    assertThat(account.role()).isEqualTo("partner");
    assertThat(account.active()).isTrue();
    AuthentikUser user = authentik.user(account.subject()).orElseThrow();
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-partners");
    assertThat(store.partnerRepository.findByStaffUserId(account.id())).isPresent();

    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .containsExactly("staff.create", "partner.create");
    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.entityType()).isEqualTo("partner");
    assertThat(entry.entityId()).isEqualTo(partner.id().toString());
    assertThat(entry.actorStaffId()).isEqualTo(actor.id());
    assertThat(entry.details())
        .containsEntry("storeName", "Cafe Central")
        .containsEntry("accountCreated", true);
    assertThat(entry.details().toString()).doesNotContain("flow_token");
  }

  @Test
  void aContactEmailOfTheRequestIsKept() {
    PartnerOnboardingInput input =
        new PartnerOnboardingInput(
            "Cafe",
            "Street 1",
            where(),
            "contact@example.ro",
            new PartnerOnboardingInput.NewAccount("maria@example.ro", "Maria"),
            null);

    assertThat(service.onboard(input, actor).partner().contactEmail())
        .isEqualTo("contact@example.ro");
  }

  @Test
  void ifTheStoreCannotBeSavedTheNewAccountIsDeactivatedAgain() {
    store.failPartnerInserts(true);

    assertThatThrownBy(() -> service.onboard(withNewAccount("maria@example.ro"), actor))
        .isInstanceOf(DataAccessResourceFailureException.class);

    StaffAccount account = accounts.findAll(true).get(0);
    assertThat(account.status()).isEqualTo("deactivated");
    AuthentikUser user = authentik.user(account.subject()).orElseThrow();
    assertThat(user.active()).isFalse();
    assertThat(store.partnerCount()).isZero();
    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .doesNotContain("partner.create");
  }

  @Test
  void theOriginalErrorIsReturnedEvenWhenTheCompensationFails() {
    store.failPartnerInserts(true);
    // The first setActive call is the compensation: the account creation does not call it.
    authentik.failOn("setActive");

    assertThatThrownBy(() -> service.onboard(withNewAccount("maria@example.ro"), actor))
        .isInstanceOf(DataAccessResourceFailureException.class);
    assertThat(store.partnerCount()).isZero();
  }

  @Test
  void aTakenEmailCreatesNothing() {
    staff("maria@example.ro", "partner", "active");
    int users = authentik.userCount();

    assertThatThrownBy(() -> service.onboard(withNewAccount("maria@example.ro"), actor))
        .satisfies(t -> assertThat(code(t)).isEqualTo("EMAIL_TAKEN"));

    assertThat(authentik.userCount()).isEqualTo(users);
    assertThat(store.partnerCount()).isZero();
  }

  @Test
  void whenAuthentikIsDownNothingIsWritten() {
    authentik.setDown(true);

    assertThatThrownBy(() -> service.onboard(withNewAccount("maria@example.ro"), actor))
        .isInstanceOf(ro.upb.traveler.admin.authentik.AuthentikException.class);

    assertThat(accounts.size()).isZero();
    assertThat(store.partnerCount()).isZero();
  }

  @Test
  void exactlyOneOfNewAccountAndStaffUserIdIsRequired() {
    PartnerOnboardingInput neither =
        new PartnerOnboardingInput("Cafe", "Street 1", where(), null, null, null);
    PartnerOnboardingInput both =
        new PartnerOnboardingInput(
            "Cafe",
            "Street 1",
            where(),
            null,
            new PartnerOnboardingInput.NewAccount("a@example.ro", "A"),
            UUID.randomUUID());

    for (PartnerOnboardingInput input : new PartnerOnboardingInput[] {neither, both}) {
      assertThatThrownBy(() -> service.onboard(input, actor))
          .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    }
    assertThat(accounts.size()).isZero();
  }

  @Test
  void aStoreCanBeAttachedToAnExistingPartnerAccount() {
    StaffAccount partner = staff("maria@example.ro", "partner", "active");
    int changes = authentik.changes().size();

    PartnerResponse.Onboarded result = service.onboard(withExisting(partner.id()), actor);

    assertThat(result.setupLink()).isNull();
    assertThat(result.partner().staffUserId()).isEqualTo(partner.id());
    assertThat(result.partner().contactEmail()).isEqualTo("store@example.ro");
    assertThat(authentik.changes()).hasSize(changes);
    assertThat(audit.last().details()).containsEntry("accountCreated", false);
  }

  @Test
  void attachingChecksTheAccount() {
    StaffAccount city = staff("city@example.ro", "city_admin", "active");
    StaffAccount off = staff("off@example.ro", "partner", "deactivated");
    StaffAccount taken = staff("taken@example.ro", "partner", "active");
    store.addPartner(taken.id(), "Other store");

    assertThatThrownBy(() -> service.onboard(withExisting(UUID.randomUUID()), actor))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> service.onboard(withExisting(city.id()), actor))
        .satisfies(t -> assertThat(code(t)).isEqualTo("NOT_A_PARTNER"));
    assertThatThrownBy(() -> service.onboard(withExisting(off.id()), actor))
        .satisfies(t -> assertThat(code(t)).isEqualTo("ACCOUNT_DEACTIVATED"));
    assertThatThrownBy(() -> service.onboard(withExisting(taken.id()), actor))
        .satisfies(t -> assertThat(code(t)).isEqualTo("STORE_EXISTS"));
    assertThat(store.partnerCount()).isEqualTo(1);
  }

  @Test
  void aFailedAttachDoesNotTouchTheExistingAccount() {
    StaffAccount partner = staff("maria@example.ro", "partner", "active");
    store.failPartnerInserts(true);

    assertThatThrownBy(() -> service.onboard(withExisting(partner.id()), actor))
        .isInstanceOf(DataAccessResourceFailureException.class);

    assertThat(accounts.findById(partner.id()).orElseThrow().active()).isTrue();
    assertThat(authentik.changes()).isEmpty();
  }

  private Partner storeWithReward(Reward[] out) {
    StaffAccount owner = staff("owner@example.ro", "partner", "active");
    Partner partner = store.addPartner(owner.id(), "Cafe Central");
    Reward reward = store.addReward("Coffee");
    store.rewardRepository.assign(reward.id(), partner.id());
    out[0] = reward;
    return partner;
  }

  private long versionOf(Reward reward) {
    return store.rewardRepository.findById(reward.id()).orElseThrow().version();
  }

  @Test
  void changingTheStoreGivesItsRewardsANewVersionAndWritesAnAuditRow() {
    Reward[] reward = new Reward[1];
    Partner partner = storeWithReward(reward);
    Reward other = store.addReward("Not offered here");
    long before = versionOf(reward[0]);
    long otherBefore = versionOf(other);

    PartnerResponse updated =
        service.update(
            partner.id(),
            new PartnerInput(
                "Cafe Nou",
                "Strada Noua 2",
                new AttractionInput.Location(45.7, 25.6),
                "c@example.ro"),
            actor);

    assertThat(updated.storeName()).isEqualTo("Cafe Nou");
    assertThat(versionOf(reward[0])).isGreaterThan(before);
    assertThat(versionOf(other)).isEqualTo(otherBefore);
    assertThat(audit.last().action()).isEqualTo("partner.update");
    assertThat(audit.last().details()).containsKeys("storeName", "address", "location.lat");
  }

  @Test
  void aChangeOfOnlyTheContactEmailOrNothingDoesNotChangeVersions() {
    Reward[] reward = new Reward[1];
    Partner partner = storeWithReward(reward);
    long before = versionOf(reward[0]);

    service.update(
        partner.id(),
        new PartnerInput(
            partner.storeName(),
            partner.address(),
            new AttractionInput.Location(partner.location().lat(), partner.location().lon()),
            "new@example.ro"),
        actor);
    assertThat(versionOf(reward[0])).isEqualTo(before);
    assertThat(audit.last().details()).containsOnlyKeys("contactEmail");

    int rows = audit.entries().size();
    service.update(
        partner.id(),
        new PartnerInput(
            partner.storeName(),
            partner.address(),
            new AttractionInput.Location(partner.location().lat(), partner.location().lon()),
            "new@example.ro"),
        actor);
    assertThat(audit.entries()).hasSize(rows);
  }

  @Test
  void deactivatingAStoreRemovesItFromTheLocationsOfItsRewards() {
    Reward[] reward = new Reward[1];
    Partner partner = storeWithReward(reward);
    long before = versionOf(reward[0]);

    PartnerResponse response = service.changeStatus(partner.id(), "deactivated", actor);

    assertThat(response.status()).isEqualTo("deactivated");
    assertThat(versionOf(reward[0])).isGreaterThan(before);
    var changed = store.rewardRepository.findChangedSince(before);
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).locations()).isEmpty();
    assertThat(audit.last().action()).isEqualTo("partner.status");

    long after = versionOf(reward[0]);
    int rows = audit.entries().size();
    service.changeStatus(partner.id(), "deactivated", actor);
    assertThat(versionOf(reward[0])).isEqualTo(after);
    assertThat(audit.entries()).hasSize(rows);
  }

  @Test
  void aPartnerFindsItsOwnStoreOnlyAndAnAccountWithoutStoreGetsNoStore() {
    StaffAccount mine = staff("mine@example.ro", "partner", "active");
    StaffAccount theirs = staff("theirs@example.ro", "partner", "active");
    Partner myStore = store.addPartner(mine.id(), "Mine");
    store.addPartner(theirs.id(), "Theirs");
    StaffUser me = new StaffUser(mine.id(), mine.email(), "partner");

    assertThat(service.myStore(me).id()).isEqualTo(myStore.id());

    StaffUser nobody = new StaffUser(UUID.randomUUID(), "x@example.ro", "partner");
    assertThatThrownBy(() -> service.myStore(nobody))
        .satisfies(t -> {
          assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(code(t)).isEqualTo("NO_STORE");
        });
  }

  @Test
  void unknownStoresAreNotFound() {
    UUID id = UUID.randomUUID();
    assertThatThrownBy(() -> service.get(id))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> service.changeStatus(id, "active", actor))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
  }
}
