package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import ro.upb.traveler.tourist.auth.AuthService;

@ExtendWith(OutputCaptureExtension.class)
class AccountErasureJobTest {

  private static final Instant NOW = Instant.parse("2026-12-20T03:30:00Z");

  private final AccountRepository accounts = mock(AccountRepository.class);
  private final AuthService auth = mock(AuthService.class);
  private final InMemoryExportStorage storage = new InMemoryExportStorage();
  private final IdentityEraser identities = mock(IdentityEraser.class);
  private final AccountErasureJob job =
      new AccountErasureJob(
          accounts,
          storage,
          auth,
          identities,
          new AccountProperties(Duration.ofDays(7), Duration.ofDays(7)),
          Clock.fixed(NOW, ZoneOffset.UTC));
  private final UUID id = UUID.randomUUID();

  private void due(UUID... ids) {
    when(accounts.findDueForErasure(
            NOW.minus(Duration.ofDays(7)), NOW.minus(Duration.ofMinutes(10))))
        .thenReturn(List.of(ids));
  }

  @Test
  void onlyAccountsOlderThanTheGracePeriodAreAsked() {
    due();

    assertThat(job.eraseDue()).isZero();

    verify(accounts)
        .findDueForErasure(NOW.minus(Duration.ofDays(7)), NOW.minus(Duration.ofMinutes(10)));
    verify(accounts, never()).erase(any());
  }

  @Test
  void anAccountIsErasedAfterItsExportFilesAndCacheEntries() {
    due(id);
    when(accounts.hasExports(id)).thenReturn(true);
    when(accounts.erase(id)).thenReturn(true);
    storage.files.put(ExportStorage.key(id, UUID.randomUUID()), new byte[] {1});
    storage.files.put(ExportStorage.key(UUID.randomUUID(), UUID.randomUUID()), new byte[] {2});

    assertThat(job.eraseDue()).isEqualTo(1);

    assertThat(storage.files.keySet()).hasSize(1).noneMatch(key -> key.contains(id.toString()));
    InOrder order = inOrder(auth, accounts);
    order.verify(auth).evictStatus(id);
    order.verify(accounts).erase(id);
  }

  @Test
  void anAccountWithoutExportsNeedsNoStorage() {
    due(id);
    when(accounts.hasExports(id)).thenReturn(false);
    when(accounts.erase(id)).thenReturn(true);
    storage.fail();

    assertThat(job.eraseDue()).isEqualTo(1);
  }

  @Test
  void whenTheStorageIsDownTheAccountIsKeptForTheNextRun() {
    due(id);
    when(accounts.hasExports(id)).thenReturn(true);
    storage.fail();

    assertThat(job.eraseDue()).isZero();

    verify(accounts, never()).erase(any());
  }

  @Test
  void oneFailingAccountDoesNotStopTheOthers() {
    UUID other = UUID.randomUUID();
    due(id, other);
    when(accounts.hasExports(id)).thenThrow(new IllegalStateException("db"));
    when(accounts.hasExports(other)).thenReturn(false);
    when(accounts.erase(other)).thenReturn(true);

    assertThat(job.eraseDue()).isEqualTo(1);
  }

  private static AccountRepository.PendingIdentity pending(String subject, Duration age) {
    return new AccountRepository.PendingIdentity(subject, NOW.minus(age));
  }

  @Test
  void aPendingIdentityIsForgottenOnlyAfterTheAdminBackendDeletedIt() {
    when(accounts.pendingIdentities()).thenReturn(List.of(pending("s-1", Duration.ofHours(1))));
    when(identities.delete("s-1")).thenReturn(IdentityEraser.Result.DELETED);

    assertThat(job.deletePendingIdentities()).isEqualTo(1);

    InOrder order = inOrder(identities, accounts);
    order.verify(identities).delete("s-1");
    order.verify(accounts).forgetIdentity("s-1");
  }

  @Test
  void whenTheAdminBackendIsDownTheSubjectStaysAndTheOthersAreTried() {
    when(accounts.pendingIdentities())
        .thenReturn(
            List.of(pending("s-1", Duration.ofHours(1)), pending("s-2", Duration.ofHours(1))));
    when(identities.delete("s-1")).thenThrow(new IllegalStateException("503"));
    when(identities.delete("s-2")).thenReturn(IdentityEraser.Result.DELETED);

    assertThat(job.deletePendingIdentities()).isEqualTo(1);

    verify(accounts, never()).forgetIdentity("s-1");
    verify(accounts).forgetIdentity("s-2");
  }

  @Test
  void aSubjectThatCanNeverBeDeletedIsDroppedAndNotCounted() {
    when(accounts.pendingIdentities()).thenReturn(List.of(pending("s-1", Duration.ofHours(1))));
    when(identities.delete("s-1")).thenReturn(IdentityEraser.Result.REFUSED);

    assertThat(job.deletePendingIdentities()).isZero();

    verify(accounts).forgetIdentity("s-1");
  }

  @Test
  void nothingIsAskedWhenNothingIsPending() {
    when(accounts.pendingIdentities()).thenReturn(List.of());

    assertThat(job.deletePendingIdentities()).isZero();

    verify(identities, never()).delete(any());
  }

  @Test
  void anOldPendingDeletionIsLoggedAsAWarning(CapturedOutput output) {
    when(accounts.pendingIdentities())
        .thenReturn(
            List.of(pending("s-old", Duration.ofDays(4)), pending("s-new", Duration.ofDays(1))));
    when(identities.delete(any())).thenThrow(new IllegalStateException("down"));

    job.deletePendingIdentities();

    assertThat(output.getAll())
        .contains("has been pending since " + NOW.minus(Duration.ofDays(4)))
        .doesNotContain("pending since " + NOW.minus(Duration.ofDays(1)) + ": it must");
  }
}
