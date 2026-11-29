package ro.upb.traveler.tourist.account;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** The data export of the tourist (AC-44): request it, list the exports, download the JSON. */
@RestController
class ExportController {

  private final ExportService exports;

  ExportController(ExportService exports) {
    this.exports = exports;
  }

  /** 202 {@code {"exportId", "status": "queued"}}; the job builds the file within seconds. */
  @PostMapping("/me/export")
  ResponseEntity<Map<String, Object>> request(CurrentUser user) {
    ExportRow export = exports.request(user.id());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("exportId", export.id());
    body.put("status", export.status());
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
  }

  /** The exports of the tourist, newest first. {@code downloadUrl} only when the file is ready. */
  @GetMapping("/me/exports")
  List<Map<String, Object>> list(CurrentUser user) {
    return exports.list(user.id()).stream().map(ExportController::item).toList();
  }

  /** Streams the JSON file of a ready export to its owner. */
  @GetMapping("/me/exports/{id}/file")
  ResponseEntity<InputStreamResource> file(CurrentUser user, @PathVariable("id") UUID id)
      throws IOException {
    ExportStorage.Stored file = exports.open(user.id(), id);
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_JSON)
        .contentLength(file.length())
        .cacheControl(CacheControl.noStore())
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment()
                .filename("traveler-export-" + id + ".json")
                .build()
                .toString())
        .body(new InputStreamResource(file.content()));
  }

  private static Map<String, Object> item(ExportRow export) {
    boolean ready = "ready".equals(export.status());
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("exportId", export.id());
    item.put("status", export.status());
    item.put("requestedAt", export.requestedAt());
    item.put("completedAt", export.completedAt());
    item.put("expiresAt", export.expiresAt());
    item.put("downloadUrl", ready ? ExportService.downloadPath(export.id()) : null);
    return item;
  }
}
