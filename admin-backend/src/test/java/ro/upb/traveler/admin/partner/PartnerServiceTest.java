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
            store.partnerRepository,
            audit,
            authentik,
            new AuthentikProperties(null, null, null, null, null, null, null),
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
        new PartnerOnboardingInput.NewAccount(email, "Maria Ionescu"));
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
  void onboardingCreatesTheStoreAndItsFirstPartnerAdminInOneFlow() {
    PartnerResponse.Onboarded result = service.onboard(withNewAccount("Maria@Example.ro"), actor);

    PartnerResponse partner = result.partner();
    assertThat(partner.storeName()).isEqualTo("Cafe Central");
    assertThat(partner.contactEmail()).isEqualTo("maria@example.ro");
    assertThat(partner.status()).isEqualTo("active");
    assertThat(result.setupLink()).startsWith("https://auth.test/if/flow/recovery/");
    assertThat(partner.staff())
        .extracting(PartnerResponse.StaffMember::email, PartnerResponse.StaffMember::role)
        .containsExactly(
            org.assertj.core.api.Assertions.tuple("maria@example.ro", "partner_admin"));

    StaffAccount account = accounts.findById(partner.staff().get(0).id()).orElseThrow();
    assertThat(account.role()).isEqualTo("partner_admin");
    assertThat(account.partnerId()).isEqualTo(partner.id());
    assertThat(account.active()).isTrue();
    AuthentikUser user = authentik.user(account.subject()).orElseThrow();
    assertThat(authentik.groupsOf(user.pk())).containsExactly("traveler-partner-admins");

    assertThat(audit.entries())
        .extracting(InMemoryAuditLog.Entry::action)
        .containsExactlyInAnyOrder("staff.create", "partner.create");
    InMemoryAuditLog.Entry entry =
        audit.entries().stream()
            .filter(e -> e.action().equals("partner.create"))
            .findFirst()
            .orElseThrow();
    assertThat(entry.entityType()).isEqualTo("partner");
    assertThat(entry.entityId()).isEqualTo(partner.id().toString());
    assertThat(entry.actorStaffId()).isEqualTo(actor.id());
    assertThat(entry.details())
        .containsEntry("storeName", "Cafe Central")
        .containsEntry("firstPartnerAdmin", "maria@example.ro");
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
            new PartnerOnboardingInput.NewAccount("maria@example.ro", "Maria"));

    assertThat(service.onboard(input, actor).partner().contactEmail())
        .isEqualTo("contact@example.ro");
  }

  @Test
  void ifTheStoreCannotBeSavedNoAccountRowIsLeftAndTheAuthentikUserIsDeactivated() {
    store.failPartnerInserts(true);

    assertThatThrownBy(() -> service.onboard(withNewAccount("maria@example.ro"), actor))
        .isInstanceOf(DataAccessResourceFailureException.class);

    assertThat(accounts.size()).isZero();
    assertThat(store.partnerCount()).isZero();
    assertThat(authentik.changes()).contains("setActive 100 false");
    assertThat(audit.entries()).isEmpty();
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

  private Partner storeWithReward(Reward[] out) {
    Partner partner = store.addPartner(UUID.randomUUID(), "Cafe Central");
    Reward reward = store.addReward(partner, "Coffee");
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
    Reward other = store.addReward(store.addPartner(UUID.randomUUID(), "Elsewhere"), "Not here");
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
  void anAccountFindsTheStoreOfItsOwnAndAnAccountWithoutStoreGetsNoStore() {
    Partner myStore = store.addPartner(UUID.randomUUID(), "Mine");
    store.addPartner(UUID.randomUUID(), "Theirs");
    StaffUser partner = new StaffUser(UUID.randomUUID(), "m@example.ro", "partner", myStore.id());
    StaffUser admin =
        new StaffUser(UUID.randomUUID(), "a@example.ro", "partner_admin", myStore.id());

    assertThat(service.myStore(partner).id()).isEqualTo(myStore.id());
    assertThat(service.myStore(admin).id()).isEqualTo(myStore.id());

    StaffUser nobody = new StaffUser(UUID.randomUUID(), "x@example.ro", "partner");
    assertThatThrownBy(() -> service.myStore(nobody))
        .satisfies(t -> {
          assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(code(t)).isEqualTo("NO_STORE");
        });
  }

  @Test
  void theListAndTheDetailShowEveryStaffAccountOfTheStore() {
    PartnerResponse created = service.onboard(withNewAccount("maria@example.ro"), actor).partner();
    accounts.add(ISSUER, "s-2", "ion@example.ro", "partner", "active", created.id());
    accounts.add(ISSUER, "s-3", "ana@example.ro", "partner_admin", "deactivated", created.id());
    accounts.add(ISSUER, "s-4", "elsewhere@example.ro", "partner", "active", UUID.randomUUID());

    assertThat(service.get(created.id()).staff())
        .extracting(PartnerResponse.StaffMember::email)
        .containsExactly("ana@example.ro", "ion@example.ro", "maria@example.ro");
    assertThat(service.list(true)).singleElement().satisfies(p -> assertThat(p.staff()).hasSize(3));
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
