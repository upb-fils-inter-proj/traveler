package ro.upb.traveler.tourist.account;

import java.io.InputStream;
import java.util.Optional;

/** Where the export files are kept (S3-compatible object storage), under {@code exports/}. */
interface ExportStorage {

  /** Key of an export file: {@code exports/{userId}/{exportId}.json}. */
  static String key(java.util.UUID userId, java.util.UUID exportId) {
    return prefix(userId) + exportId + ".json";
  }

  /** Common prefix of all export files of a user. */
  static String prefix(java.util.UUID userId) {
    return "exports/" + userId + "/";
  }

  /**
   * @throws ExportStorageUnavailableException when the storage is not configured or cannot be
   *     reached
   */
  void put(String key, byte[] content);

  /** Opens a file; the caller closes the stream. Empty when there is no such file. */
  Optional<Stored> open(String key);

  /** Deletes a file; a missing file is not an error. */
  void delete(String key);

  /** Deletes every file whose key starts with the prefix. */
  void deletePrefix(String prefix);

  record Stored(InputStream content, long length) {}
}
