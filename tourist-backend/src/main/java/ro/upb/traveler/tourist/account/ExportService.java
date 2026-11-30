package ro.upb.traveler.tourist.account;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The requests of a tourist for a copy of their data (POST /me/export and the downloads). */
@Service
class ExportService {

  private final ExportRepository exports;
  private final ExportStorage storage;
  private final Clock clock;

  ExportService(ExportRepository exports, ExportStorage storage, Clock clock) {
    this.exports = exports;
    this.storage = storage;
    this.clock = clock;
  }

  /**
   * Queues an export. A tourist who already has one queued or running gets that one, so repeated
   * taps do not fill the queue.
   */
  ExportRow request(UUID userId) {
    return exports.findInProgress(userId).orElseGet(() -> exports.insert(userId));
  }

  /** The exports of the tourist, newest first, without the expired ones. */
  List<ExportRow> list(UUID userId) {
    Instant now = clock.instant();
    return exports.listOf(userId).stream().filter(e -> !e.isExpired(now)).toList();
  }

  /** The download of a ready export of this tourist. The caller closes the stream. */
  ExportStorage.Stored open(UUID userId, UUID exportId) {
    ExportRow export = exports.find(userId, exportId).orElseThrow(AccountException::notFound);
    if (export.isExpired(clock.instant())) {
      throw AccountException.expired();
    }
    if (!"ready".equals(export.status())) {
      throw AccountException.notReady();
    }
    return storage.open(export.fileKey()).orElseThrow(AccountException::expired);
  }

  /** The path of the file of a ready export, as the app uses it. */
  static String downloadPath(UUID exportId) {
    return "/me/exports/" + exportId + "/file";
  }
}
