package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ExportServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

  private final ExportRepository exports = mock(ExportRepository.class);
  private final InMemoryExportStorage storage = new InMemoryExportStorage();
  private final ExportService service =
      new ExportService(exports, storage, Clock.fixed(NOW, ZoneOffset.UTC));
  private final UUID userId = UUID.randomUUID();
  private final UUID exportId = UUID.randomUUID();

  private ExportRow row(String status, Instant expiresAt) {
    return new ExportRow(
        exportId,
        userId,
        status,
        NOW.minusSeconds(60),
        null,
        expiresAt,
        ExportStorage.key(userId, exportId));
  }

  @Test
  void aSecondRequestWhileOneIsQueuedReturnsThatOne() {
    ExportRow queued = row("queued", null);
    when(exports.findInProgress(userId)).thenReturn(Optional.of(queued));

    assertThat(service.request(userId)).isSameAs(queued);

    verify(exports, never()).insert(userId);
  }

  @Test
  void aRequestWithoutOneInProgressQueuesANewExport() {
    ExportRow queued = row("queued", null);
    when(exports.findInProgress(userId)).thenReturn(Optional.empty());
    when(exports.insert(userId)).thenReturn(queued);

    assertThat(service.request(userId)).isSameAs(queued);
  }

  @Test
  void theListLeavesOutExpiredExports() {
    ExportRow valid = row("ready", NOW.plusSeconds(10));
    ExportRow expired =
        new ExportRow(UUID.randomUUID(), userId, "ready", NOW, NOW, NOW.minusSeconds(1), "k");
    when(exports.listOf(userId)).thenReturn(List.of(valid, expired));

    assertThat(service.list(userId)).containsExactly(valid);
  }

  @Test
  void theOwnerDownloadsTheFile() throws IOException {
    when(exports.find(userId, exportId)).thenReturn(Optional.of(row("ready", NOW.plusSeconds(10))));
    storage.put(ExportStorage.key(userId, exportId), "{}".getBytes());

    try (var file = service.open(userId, exportId).content()) {
      assertThat(new String(file.readAllBytes())).isEqualTo("{}");
    }
  }

  @Test
  void someoneElsesExportIsNotFound() {
    when(exports.find(userId, exportId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.open(userId, exportId))
        .isInstanceOfSatisfying(
            AccountException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
  }

  @Test
  void anExportThatIsNotReadyIsAConflict() {
    when(exports.find(userId, exportId)).thenReturn(Optional.of(row("queued", null)));

    assertThatThrownBy(() -> service.open(userId, exportId))
        .isInstanceOfSatisfying(
            AccountException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
  }

  @Test
  void anExpiredExportIsGone() {
    when(exports.find(userId, exportId)).thenReturn(Optional.of(row("ready", NOW.minusSeconds(1))));

    assertThatThrownBy(() -> service.open(userId, exportId))
        .isInstanceOfSatisfying(
            AccountException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.GONE));
  }
}
