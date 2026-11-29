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
import org.mockito.InOrder;
import ro.upb.traveler.tourist.auth.AuthService;

class AccountErasureJobTest {

  private static final Instant NOW = Instant.parse("2026-12-20T03:30:00Z");

  private final AccountRepository accounts = mock(AccountRepository.class);
  private final AuthService auth = mock(AuthService.class);
  private final InMemoryExportStorage storage = new InMemoryExportStorage();
  private final AccountErasureJob job =
      new AccountErasureJob(
          accounts,
          storage,
          auth,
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
}
