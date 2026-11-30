package ro.upb.traveler.admin.reward;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.staff.StaffAccount;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;

class RewardServiceTest {

  private static final String ISSUER = "https://auth.test/application/o/traveler-admin/";

  private final InMemoryStaffAccountRepository accounts = new InMemoryStaffAccountRepository();
  private final InMemoryAuditLog audit = new InMemoryAuditLog();
  private final InMemoryRewardStore store = new InMemoryRewardStore();
  private final StaffUser admin =
      new StaffUser(UUID.randomUUID(), "root@example.ro", "traveler_admin");
  private RewardService service;

  private StaffUser ownerA;
  private StaffUser ownerB;
  private Partner storeA;
  private Partner storeB;

  @BeforeEach
  void setUp() {
    service =
        new RewardService(
            store.rewardRepository,
            store.partnerRepository,
            accounts,
            audit,
            TransactionOperations.withoutTransaction());
    ownerA = partnerAccount("a@example.ro");
    ownerB = partnerAccount("b@example.ro");
    storeA = store.addPartner(ownerA.id(), "Cafe A");
    storeB = store.addPartner(ownerB.id(), "Cafe B");
  }

  private StaffUser partnerAccount(String email) {
    StaffAccount account = accounts.add(ISSUER, "sub-" + email, email, "partner", "active");
    return new StaffUser(account.id(), email, "partner");
  }

  private static CreateRewardInput input(String title, List<UUID> partnerIds) {
    return new CreateRewardInput(title, "Description", 150, 30, null, null, partnerIds);
  }

  private static RewardInput content(String title) {
    return new RewardInput(title, "Description", 150, 30, null, null);
  }

  private static Object code(Throwable t) {
    return ((ErrorResponseException) t).getBody().getProperties().get("code");
  }

  private static HttpStatus status(Throwable t) {
    return HttpStatus.valueOf(((ErrorResponseException) t).getStatusCode().value());
  }

  private RewardResponse offered(String title, Partner... stores) {
    return service.create(
        input(title, java.util.Arrays.stream(stores).map(Partner::id).toList()), admin);
  }

  @Test
  void createStoresTheRewardWithItsStoresAnAuditRowAndAVersion() {
    RewardResponse created = offered("  Free coffee ", storeA, storeB);

    assertThat(created.title()).isEqualTo("Free coffee");
    assertThat(created.status()).isEqualTo("active");
    assertThat(created.pointCost()).isEqualTo(150);
    assertThat(created.voucherValidDays()).isEqualTo(30);
    assertThat(created.version()).isPositive();
    assertThat(created.assignments())
        .extracting(
            RewardResponse.AssignmentResponse::storeName, RewardResponse.AssignmentResponse::status)
        .containsExactly(
            org.assertj.core.api.Assertions.tuple("Cafe A", "active"),
            org.assertj.core.api.Assertions.tuple("Cafe B", "active"));
    assertThat(audit.entries()).hasSize(1);
    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("reward.create");
    assertThat(entry.entityType()).isEqualTo("reward");
    assertThat(entry.entityId()).isEqualTo(created.id().toString());
    assertThat(entry.actorStaffId()).isEqualTo(admin.id());
    assertThat(entry.details()).containsEntry("title", "Free coffee").containsKey("partnerIds");

    var changed = store.rewardRepository.findChangedSince(0);
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).locations()).hasSize(2);
  }

  @Test
  void aRewardWithoutStoresIsAllowed() {
    RewardResponse created = service.create(input("Later", null), admin);

    assertThat(created.assignments()).isEmpty();
  }

  @Test
  void createRefusesUnknownAndDeactivatedStoresAndStoresNothing() {
    store.partnerRepository.updateStatus(storeB.id(), Partner.DEACTIVATED);

    assertThatThrownBy(() -> offered("X", storeA, storeB))
        .satisfies(t -> assertThat(code(t)).isEqualTo("PARTNER_DEACTIVATED"));
    assertThatThrownBy(() -> service.create(input("X", List.of(UUID.randomUUID())), admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));

    assertThat(store.rewardRepository.findAll(true)).isEmpty();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void theAvailabilityWindowMustEndAfterItStarts() {
    Instant from = Instant.parse("2026-12-20T00:00:00Z");
    CreateRewardInput bad = new CreateRewardInput("X", "D", 10, 10, from, from, null);

    assertThatThrownBy(() -> service.create(bad, admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThatThrownBy(() ->
            service.update(offered("Y").id(), new RewardInput("Y", "D", 10, 10, from, from), admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void everyVersionIsNewerThanThePreviousOne() {
    RewardResponse first = offered("One", storeA);
    RewardResponse second = offered("Two", storeA);

    assertThat(second.version()).isGreaterThan(first.version());
  }

  @Test
  void updateChangesTheRewardBumpsTheVersionAndAuditsTheChangedFields() {
    RewardResponse created = offered("Coffee", storeA);

    RewardResponse updated =
        service.update(
            created.id(), new RewardInput("Coffee", "Description", 200, 45, null, null), admin);

    assertThat(updated.pointCost()).isEqualTo(200);
    assertThat(updated.voucherValidDays()).isEqualTo(45);
    assertThat(updated.version()).isGreaterThan(created.version());
    assertThat(audit.last().action()).isEqualTo("reward.update");
    assertThat(audit.last().details()).containsOnlyKeys("pointCost", "voucherValidDays");
  }

  @Test
  void anUpdateWithoutChangesDoesNotBumpTheVersionOrAudit() {
    RewardResponse created = offered("Coffee", storeA);
    int rows = audit.entries().size();

    RewardResponse same = service.update(created.id(), content("Coffee"), admin);

    assertThat(same.version()).isEqualTo(created.version());
    assertThat(audit.entries()).hasSize(rows);
  }

  @Test
  void deactivatingKeepsTheRewardInTheInternalViewWithItsStatus() {
    RewardResponse created = offered("Coffee", storeA);

    RewardResponse off = service.changeStatus(created.id(), "deactivated", admin);

    assertThat(off.status()).isEqualTo("deactivated");
    assertThat(off.version()).isGreaterThan(created.version());
    assertThat(audit.last().action()).isEqualTo("reward.status");
    var changed = store.rewardRepository.findChangedSince(created.version());
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).reward().status()).isEqualTo("deactivated");

    assertThat(service.list(false)).isEmpty();
    assertThat(service.list(true)).hasSize(1);

    RewardResponse on = service.changeStatus(created.id(), "active", admin);
    assertThat(on.status()).isEqualTo("active");
  }

  @Test
  void assigningAddsStoresAndGivesBackARemovedOne() {
    RewardResponse created = offered("Coffee", storeA);
    service.removeFromMyStore(created.id(), "The machine is broken", ownerA);

    RewardResponse after = service.assign(created.id(), List.of(storeA.id(), storeB.id()), admin);

    assertThat(after.assignments())
        .extracting(RewardResponse.AssignmentResponse::status)
        .containsExactly("active", "active");
    assertThat(after.assignments().get(0).removalReason()).isNull();
    assertThat(audit.last().action()).isEqualTo("reward.assign");
    assertThat(audit.last().details().get("partnerIds").toString())
        .contains(storeA.id().toString(), storeB.id().toString());
  }

  @Test
  void assigningAnAlreadyActiveStoreChangesNothing() {
    RewardResponse created = offered("Coffee", storeA);
    int rows = audit.entries().size();

    RewardResponse same = service.assign(created.id(), List.of(storeA.id()), admin);

    assertThat(same.version()).isEqualTo(created.version());
    assertThat(audit.entries()).hasSize(rows);
  }

  @Test
  void assigningChecksTheRewardAndTheStores() {
    RewardResponse created = offered("Coffee");
    store.partnerRepository.updateStatus(storeB.id(), Partner.DEACTIVATED);

    assertThatThrownBy(() -> service.assign(UUID.randomUUID(), List.of(storeA.id()), admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> service.assign(created.id(), List.of(UUID.randomUUID()), admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> service.assign(created.id(), List.of(storeB.id()), admin))
        .satisfies(t -> assertThat(code(t)).isEqualTo("PARTNER_DEACTIVATED"));
  }

  @Test
  void aPartnerRemovesTheRewardFromItsOwnStoreWithAReason() {
    RewardResponse created = offered("Coffee", storeA, storeB);

    StoreRewardResponse removed =
        service.removeFromMyStore(created.id(), "  The machine is broken  ", ownerA);

    assertThat(removed.assignmentStatus()).isEqualTo("removed");
    assertThat(removed.removalReason()).isEqualTo("The machine is broken");
    assertThat(removed.removedAt()).isNotNull();
    RewardResponse now = service.get(created.id());
    assertThat(now.version()).isGreaterThan(created.version());
    assertThat(now.status()).isEqualTo("active");
    assertThat(now.assignments())
        .extracting(
            RewardResponse.AssignmentResponse::storeName, RewardResponse.AssignmentResponse::status)
        .containsExactly(
            org.assertj.core.api.Assertions.tuple("Cafe A", "removed"),
            org.assertj.core.api.Assertions.tuple("Cafe B", "active"));
    assertThat(now.assignments().get(0).removedBy()).isEqualTo(ownerA.id());

    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("reward.assignment-removed");
    assertThat(entry.actorStaffId()).isEqualTo(ownerA.id());
    assertThat(entry.entityId()).isEqualTo(created.id().toString());
    assertThat(entry.details())
        .containsEntry("reason", "The machine is broken")
        .containsEntry("storeName", "Cafe A")
        .containsEntry("removedByRole", "partner")
        .containsEntry("partnerId", storeA.id().toString());

    var location =
        store.rewardRepository.findChangedSince(created.version()).rewards().get(0).locations();
    assertThat(location).extracting(RewardLocation::name).containsExactly("Cafe B");
  }

  @Test
  void aReasonUnderTenCharactersAfterTrimmingIsRefused() {
    RewardResponse created = offered("Coffee", storeA);

    for (String reason : new String[] {"", "   ", "too short", "   123456789   "}) {
      assertThatThrownBy(() -> service.removeFromMyStore(created.id(), reason, ownerA))
          .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    }
    assertThat(service.get(created.id()).assignments().get(0).status()).isEqualTo("active");
    assertThat(service.get(created.id()).version()).isEqualTo(created.version());
  }

  @Test
  void aReasonOfExactlyTenCharactersAfterTrimmingIsAccepted() {
    RewardResponse created = offered("Coffee", storeA);

    StoreRewardResponse removed =
        service.removeFromMyStore(created.id(), "   1234567890   ", ownerA);

    assertThat(removed.assignmentStatus()).isEqualTo("removed");
    assertThat(removed.removalReason()).isEqualTo("1234567890");
  }

  @Test
  void removingARewardLeavesItsStatusAndIssuedVouchersAlone() {
    // Vouchers live in the tourist backend and keep their own copy of the reward title; the
    // removal only changes the assignment and the reward version, so nothing there is invalidated
    // and the reward itself stays active for the other stores (AC: issued vouchers stay valid).
    RewardResponse created = offered("Coffee", storeA, storeB);

    service.removeFromMyStore(created.id(), "Not selling it any more", ownerA);

    RewardResponse after = service.get(created.id());
    assertThat(after.status()).isEqualTo("active");
    assertThat(after.title()).isEqualTo("Coffee");
    assertThat(
            store.rewardRepository.findChangedSince(created.version()).rewards().get(0).locations())
        .extracting(RewardLocation::partnerId)
        .containsExactly(storeB.id());
  }

  @Test
  void aPartnerCannotTouchARewardOfAnotherStore() {
    RewardResponse onlyAtB = offered("Only at B", storeB);

    assertThatThrownBy(() -> service.removeFromMyStore(onlyAtB.id(), "Trying to remove it", ownerA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(
            () -> service.removeFromMyStore(UUID.randomUUID(), "Trying to remove it", ownerA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));

    assertThat(service.get(onlyAtB.id()).assignments().get(0).status()).isEqualTo("active");
    assertThat(service.myRewards(ownerA)).isEmpty();
    assertThat(service.myRewards(ownerB))
        .extracting(StoreRewardResponse::title)
        .containsExactly("Only at B");
  }

  @Test
  void removingFromOneStoreLeavesTheOtherStoreAndTheRewardAlone() {
    RewardResponse created = offered("Coffee", storeA, storeB);

    service.removeFromMyStore(created.id(), "Not selling it any more", ownerA);

    assertThat(service.myRewards(ownerB).get(0).assignmentStatus()).isEqualTo("active");
    assertThat(service.myRewards(ownerA).get(0).assignmentStatus()).isEqualTo("removed");
    assertThat(service.myRewards(ownerA).get(0).removalReason())
        .isEqualTo("Not selling it any more");
  }

  @Test
  void removingTwiceIsAConflict() {
    RewardResponse created = offered("Coffee", storeA);
    service.removeFromMyStore(created.id(), "Not selling it any more", ownerA);

    assertThatThrownBy(
            () -> service.removeFromMyStore(created.id(), "Not selling it any more", ownerA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("ALREADY_REMOVED"));
  }

  @Test
  void aPartnerWithoutStoreOrWithADeactivatedStoreCannotRemove() {
    RewardResponse created = offered("Coffee", storeA);
    StaffUser noStore = partnerAccount("none@example.ro");

    assertThatThrownBy(
            () -> service.removeFromMyStore(created.id(), "Not selling it any more", noStore))
        .satisfies(t -> assertThat(code(t)).isEqualTo("NO_STORE"));
    assertThatThrownBy(() -> service.myRewards(noStore))
        .satisfies(t -> assertThat(code(t)).isEqualTo("NO_STORE"));

    store.partnerRepository.updateStatus(storeA.id(), Partner.DEACTIVATED);
    assertThatThrownBy(
            () -> service.removeFromMyStore(created.id(), "Not selling it any more", ownerA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("STORE_DEACTIVATED"));
  }

  @Test
  void travelerAdministrationSeesEveryRemovalWithItsReasonAndWhoRemovedIt() {
    RewardResponse coffee = offered("Coffee", storeA, storeB);
    RewardResponse cake = offered("Cake", storeA);
    service.removeFromMyStore(coffee.id(), "The machine is broken", ownerA);
    service.removeFromMyStore(cake.id(), "We stopped baking cakes", ownerA);
    service.removeFromStore(coffee.id(), storeB.id(), "Wrong store for this offer", admin);

    List<RemovalResponse> all = service.removals(null, null);

    assertThat(all).hasSize(3);
    assertThat(all)
        .extracting(RemovalResponse::reason)
        .containsExactlyInAnyOrder(
            "The machine is broken", "We stopped baking cakes", "Wrong store for this offer");
    RemovalResponse byPartner =
        all.stream()
            .filter(r -> r.reason().equals("The machine is broken"))
            .findFirst()
            .orElseThrow();
    assertThat(byPartner.rewardTitle()).isEqualTo("Coffee");
    assertThat(byPartner.storeName()).isEqualTo("Cafe A");
    assertThat(byPartner.removedBy().email()).isEqualTo("a@example.ro");
    assertThat(byPartner.removedBy().role()).isEqualTo("partner");
    assertThat(all.get(0).removedAt()).isAfterOrEqualTo(all.get(2).removedAt());

    assertThat(service.removals(storeB.id(), null)).hasSize(1);
    assertThat(service.removals(null, cake.id())).hasSize(1);
    assertThat(service.removals(storeB.id(), cake.id())).isEmpty();
  }

  @Test
  void anAdministratorRemovalNeedsAReasonAndAnAssignment() {
    RewardResponse created = offered("Coffee", storeA);

    assertThatThrownBy(() -> service.removeFromStore(created.id(), storeA.id(), "short", admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThatThrownBy(
            () -> service.removeFromStore(created.id(), storeB.id(), "A long enough reason", admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() ->
            service.removeFromStore(UUID.randomUUID(), storeA.id(), "A long enough reason", admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() ->
            service.removeFromStore(created.id(), UUID.randomUUID(), "A long enough reason", admin))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void theListIsSortedByTitle() {
    offered("Zebra");
    offered("Ananas");

    assertThat(service.list(true))
        .extracting(RewardResponse::title)
        .containsExactly("Ananas", "Zebra");
  }
}
