package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.account.ExportData.Account;

class ExportJobTest {

  private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

  private final ExportRepository exports = mock(ExportRepository.class);
  private final ExportDataRepository data = mock(ExportDataRepository.class);
  private final InMemoryExportStorage storage = new InMemoryExportStorage();
  private final ExportJob job =
      new ExportJob(
          exports,
          data,
          JsonMapper.builder().findAndAddModules().build(),
          storage,
          new AccountProperties(Duration.ofDays(7), Duration.ofDays(7)),
          Clock.fixed(NOW, ZoneOffset.UTC));
  private final UUID userId = UUID.randomUUID();
  private final UUID exportId = UUID.randomUUID();

  private ExportRow queued() {
    return new ExportRow(exportId, userId, "running", NOW.minusSeconds(5), null, null, null);
  }

  private ExportData someData() {
    return new ExportData(
        new Account(userId, "active", NOW, null),
        null,
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of());
  }

  @Test
  void aQueuedExportIsStoredUnderTheUsersPrefixAndKeptForSevenDays() {
    when(exports.claimQueued(5)).thenReturn(List.of(queued()));
    when(data.load(eq(userId), any())).thenReturn(someData());

    int ready = job.processQueued();

    String key = "exports/" + userId + "/" + exportId + ".json";
    assertThat(ready).isEqualTo(1);
    assertThat(storage.files).containsOnlyKeys(key);
    assertThat(new String(storage.files.get(key))).contains(exportId.toString());
    verify(exports).markReady(exportId, key, NOW, NOW.plus(Duration.ofDays(7)));
  }

  @Test
  void theLocationsOfTheLastThirtyDaysAreRead() {
    when(exports.claimQueued(5)).thenReturn(List.of(queued()));
    when(data.load(eq(userId), any())).thenReturn(someData());

    job.processQueued();

    verify(data).load(userId, NOW.minus(Duration.ofDays(30)));
  }

  @Test
  void aFailureQueuesTheExportAgainUntilTheThirdAttempt() {
    when(exports.claimQueued(5)).thenReturn(List.of(queued()));
    when(data.load(eq(userId), any())).thenReturn(someData());
    storage.fail();

    int ready = job.processQueued();

    assertThat(ready).isZero();
    assertThat(storage.files).isEmpty();
    verify(exports).markFailedAttempt(exportId, 3);
    verify(exports, never()).markReady(any(), any(), any(), any());
  }

  @Test
  void aStuckRunningExportIsQueuedAgainAfterTenMinutes() {
    job.processQueued();

    verify(exports).requeueStale(NOW.minus(Duration.ofMinutes(10)));
  }

  @Test
  void theCleanupDeletesTheFileAndTheRowOfAnExpiredExport() {
    ExportCleanupJob cleanup =
        new ExportCleanupJob(
            exports,
            storage,
            new AccountProperties(Duration.ofDays(7), Duration.ofDays(7)),
            Clock.fixed(NOW, ZoneOffset.UTC));
    String key = ExportStorage.key(userId, exportId);
    storage.files.put(key, new byte[] {1});
    when(exports.findToClean(NOW, NOW.minus(Duration.ofDays(7))))
        .thenReturn(
            List.of(
                new ExportRow(
                    exportId,
                    userId,
                    "ready",
                    NOW.minus(Duration.ofDays(8)),
                    NOW.minus(Duration.ofDays(8)),
                    NOW.minusSeconds(1),
                    key)));

    int deleted = cleanup.deleteExpired();

    assertThat(deleted).isEqualTo(1);
    assertThat(storage.files).isEmpty();
    verify(exports).delete(exportId);
  }

  @Test
  void theCleanupKeepsTheRowWhenTheStorageIsDown() {
    ExportCleanupJob cleanup =
        new ExportCleanupJob(
            exports,
            storage,
            new AccountProperties(Duration.ofDays(7), Duration.ofDays(7)),
            Clock.fixed(NOW, ZoneOffset.UTC));
    String key = ExportStorage.key(userId, exportId);
    when(exports.findToClean(any(), any()))
        .thenReturn(
            List.of(new ExportRow(exportId, userId, "ready", NOW, NOW, NOW.minusSeconds(1), key)));
    storage.fail();

    assertThat(cleanup.deleteExpired()).isZero();

    verify(exports, never()).delete(any());
  }
}
