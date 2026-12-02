package ro.upb.traveler.admin.reward;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;

class RewardServiceTest {

  private final InMemoryStaffAccountRepository accounts = new InMemoryStaffAccountRepository();
  private final InMemoryAuditLog audit = new InMemoryAuditLog();
  private final InMemoryRewardStore store = new InMemoryRewardStore();
  private RewardService service;

  private Partner storeA;
  private Partner storeB;
  private StaffUser adminA;
  private StaffUser adminA2;
  private StaffUser adminB;

  @BeforeEach
  void setUp() {
    service =
        new RewardService(
            store.rewardRepository,
            store.partnerRepository,
            accounts,
            audit,
            TransactionOperations.withoutTransaction());
    storeA = store.addPartner(UUID.randomUUID(), "Cafe A");
    storeB = store.addPartner(UUID.randomUUID(), "Cafe B");
    // A store has several accounts: both admins of store A act on the same rewards.
    adminA = account("a@example.ro", StaffUser.PARTNER_ADMIN, storeA);
    adminA2 = account("a2@example.ro", StaffUser.PARTNER_ADMIN, storeA);
    adminB = account("b@example.ro", StaffUser.PARTNER_ADMIN, storeB);
  }

  private static StaffUser account(String email, String role, Partner store) {
    return new StaffUser(UUID.randomUUID(), email, role, store.id());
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

  @Test
  void createStoresTheRewardForTheStoreOfTheAccountWithAnAuditRowAndAVersion() {
    StoreRewardResponse created = service.createForMyStore(content("  Free coffee "), adminA);

    assertThat(created.title()).isEqualTo("Free coffee");
    assertThat(created.rewardStatus()).isEqualTo("active");
    assertThat(created.assignmentStatus()).isEqualTo("active");
    Reward row = store.rewardRepository.findById(created.rewardId()).orElseThrow();
    assertThat(row.partnerId()).isEqualTo(storeA.id());
    assertThat(row.version()).isPositive();
    assertThat(audit.entries()).hasSize(1);
    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("reward.create");
    assertThat(entry.entityType()).isEqualTo("reward");
    assertThat(entry.entityId()).isEqualTo(created.rewardId().toString());
    assertThat(entry.actorStaffId()).isEqualTo(adminA.id());
    assertThat(entry.details())
        .containsEntry("title", "Free coffee")
        .containsEntry("partnerId", storeA.id().toString());

    var changed = store.rewardRepository.findChangedSince(0);
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).locations())
        .extracting(RewardLocation::partnerId)
        .containsExactly(storeA.id());
  }

  @Test
  void theAvailabilityWindowMustEndAfterItStarts() {
    Instant from = Instant.parse("2026-12-20T00:00:00Z");
    RewardInput bad = new RewardInput("X", "D", 10, 10, from, from);

    assertThatThrownBy(() -> service.createForMyStore(bad, adminA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    assertThat(store.rewardRepository.findAll(true)).isEmpty();
  }

  @Test
  void anAccountWithoutAStoreGetsNoStore() {
    StaffUser nobody = new StaffUser(UUID.randomUUID(), "n@example.ro", "partner_admin");

    assertThatThrownBy(() -> service.createForMyStore(content("X"), nobody))
        .satisfies(t -> {
          assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(code(t)).isEqualTo("NO_STORE");
        });
    assertThatThrownBy(() -> service.myRewards(nobody))
        .satisfies(t -> assertThat(code(t)).isEqualTo("NO_STORE"));
  }

  @Test
  void everyAdminOfTheStoreSeesAndEditsTheSameRewardsAndNoOtherStoreDoes() {
    UUID id = service.createForMyStore(content("Coffee"), adminA).rewardId();
    service.createForMyStore(content("Tea"), adminB);

    assertThat(service.myRewards(adminA2))
        .extracting(StoreRewardResponse::title)
        .containsExactly("Coffee");
    assertThat(service.myRewards(adminB))
        .extracting(StoreRewardResponse::title)
        .containsExactly("Tea");

    StoreRewardResponse edited =
        service.updateOfMyStore(
            id, new RewardInput("Coffee+", "New", 200, 10, null, null), adminA2);

    assertThat(edited)
        .extracting(StoreRewardResponse::title, StoreRewardResponse::pointCost)
        .containsExactly("Coffee+", 200);
    assertThat(audit.last().actorStaffId()).isEqualTo(adminA2.id());
  }

  @Test
  void updateChangesTheVersionOnlyWhenSomethingChanged() {
    UUID id = service.createForMyStore(content("Coffee"), adminA).rewardId();
    long before = store.rewardRepository.findById(id).orElseThrow().version();
    int rows = audit.entries().size();

    service.updateOfMyStore(id, content("Coffee"), adminA);
    assertThat(store.rewardRepository.findById(id).orElseThrow().version()).isEqualTo(before);
    assertThat(audit.entries()).hasSize(rows);

    service.updateOfMyStore(
        id, new RewardInput("Coffee", "Description", 175, 30, null, null), adminA);
    assertThat(store.rewardRepository.findById(id).orElseThrow().version()).isGreaterThan(before);
    assertThat(audit.last().action()).isEqualTo("reward.update");
    assertThat(audit.last().details()).containsOnlyKeys("pointCost");
  }

  @Test
  void aRewardOfAnotherStoreIsAnsweredLikeOneThatDoesNotExist() {
    UUID ofB = service.createForMyStore(content("Tea"), adminB).rewardId();
    audit.reset();

    assertThatThrownBy(() -> service.updateOfMyStore(ofB, content("Hacked"), adminA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(() -> service.deactivateInMyStore(ofB, "A reason long enough", adminA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
    assertThatThrownBy(
            () -> service.deactivateInMyStore(UUID.randomUUID(), "A reason long enough", adminA))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));

    Reward row = store.rewardRepository.findById(ofB).orElseThrow();
    assertThat(row.title()).isEqualTo("Tea");
    assertThat(row.active()).isTrue();
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void deactivatingNeedsAReasonOfTenCharactersAfterTrimming() {
    UUID id = service.createForMyStore(content("Coffee"), adminA).rewardId();

    for (String reason : new String[] {null, "", "         ", "short", "  123456789  "}) {
      assertThatThrownBy(() -> service.deactivateInMyStore(id, reason, adminA))
          .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.BAD_REQUEST));
    }
    assertThat(store.rewardRepository.findById(id).orElseThrow().active()).isTrue();

    service.deactivateInMyStore(id, "  1234567890  ", adminA);
    assertThat(store.rewardRepository.findAssignment(id, storeA.id()).orElseThrow().removalReason())
        .isEqualTo("1234567890");
  }

  @Test
  void deactivatingHidesTheRewardKeepsTheReasonInTheHistoryAndTakesAVersion() {
    UUID id = service.createForMyStore(content("Coffee"), adminA).rewardId();
    long before = store.rewardRepository.findById(id).orElseThrow().version();

    StoreRewardResponse done = service.deactivateInMyStore(id, "The machine is broken", adminA2);

    assertThat(done.rewardStatus()).isEqualTo("deactivated");
    assertThat(done.assignmentStatus()).isEqualTo("removed");
    assertThat(done.removalReason()).isEqualTo("The machine is broken");
    Reward row = store.rewardRepository.findById(id).orElseThrow();
    assertThat(row.active()).isFalse();
    assertThat(row.version()).isGreaterThan(before);
    assertThat(audit.last().action()).isEqualTo("reward.deactivate");
    assertThat(audit.last().details())
        .containsEntry("reason", "The machine is broken")
        .containsEntry("removedByRole", "partner_admin")
        .containsEntry("partnerId", storeA.id().toString());

    var changed = store.rewardRepository.findChangedSince(before);
    assertThat(changed.rewards()).hasSize(1);
    assertThat(changed.rewards().get(0).locations()).isEmpty();

    assertThat(service.removals(null, null))
        .extracting(
            RemovalResponse::rewardTitle,
            RemovalResponse::storeName,
            RemovalResponse::reason,
            r -> r.removedBy().id())
        .containsExactly(tuple("Coffee", "Cafe A", "The machine is broken", adminA2.id()));

    // A deactivated reward cannot be changed or deactivated again.
    assertThatThrownBy(() -> service.deactivateInMyStore(id, "Once more, please", adminA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("REWARD_DEACTIVATED"));
    assertThatThrownBy(() -> service.updateOfMyStore(id, content("Again"), adminA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("REWARD_DEACTIVATED"));
  }

  @Test
  void aDeactivatedStoreCannotChangeItsRewards() {
    UUID id = service.createForMyStore(content("Coffee"), adminA).rewardId();
    store.partnerRepository.updateStatus(storeA.id(), Partner.DEACTIVATED);

    assertThatThrownBy(() -> service.createForMyStore(content("New"), adminA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("STORE_DEACTIVATED"));
    assertThatThrownBy(() -> service.updateOfMyStore(id, content("New"), adminA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("STORE_DEACTIVATED"));
    assertThatThrownBy(() -> service.deactivateInMyStore(id, "A reason long enough", adminA))
        .satisfies(t -> assertThat(code(t)).isEqualTo("STORE_DEACTIVATED"));
    // The list of the store still works.
    assertThat(service.myRewards(adminA)).hasSize(1);
  }

  @Test
  void theAdministrationListHasEveryRewardWithItsStoreSortedByTitle() {
    service.createForMyStore(content("Zebra"), adminA);
    UUID tea = service.createForMyStore(content("Tea"), adminB).rewardId();
    service.deactivateInMyStore(tea, "Out of stock for good", adminB);

    assertThat(service.list(false))
        .extracting(RewardResponse::title, RewardResponse::storeName)
        .containsExactly(tuple("Zebra", "Cafe A"));
    assertThat(service.list(true))
        .extracting(RewardResponse::title, RewardResponse::storeName, RewardResponse::status)
        .containsExactly(tuple("Tea", "Cafe B", "deactivated"), tuple("Zebra", "Cafe A", "active"));
    assertThat(service.get(tea).removalReason()).isEqualTo("Out of stock for good");
    assertThatThrownBy(() -> service.get(UUID.randomUUID()))
        .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void anAutomaticRemovalWithoutAStaffMemberIsInTheHistoryToo() {
    Reward old = store.addReward(storeA, "Old offer");
    store.deactivate(old, "Removed automatically: moved to one store.");

    assertThat(service.removals(null, null))
        .singleElement()
        .satisfies(r -> {
          assertThat(r.reason()).startsWith("Removed automatically");
          assertThat(r.removedBy().id()).isNull();
          assertThat(r.removedBy().email()).isNull();
        });
  }
}
