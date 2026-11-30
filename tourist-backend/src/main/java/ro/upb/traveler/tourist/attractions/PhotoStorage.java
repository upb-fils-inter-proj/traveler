package ro.upb.traveler.tourist.attractions;

import java.io.InputStream;
import java.util.Optional;

/** Where the photos are kept (S3-compatible object storage). This backend only reads them. */
interface PhotoStorage {

  /**
   * Opens a photo. The caller must close the stream.
   *
   * @return empty when there is no object with this key
   * @throws StorageUnavailableException when the storage is not configured or cannot be reached
   */
  Optional<Photo> open(String key);

  /**
   * Checks that the storage answers (used by the health monitor). Does nothing while the storage is
   * not configured.
   *
   * @throws StorageUnavailableException when the storage cannot be reached
   */
  default void ping() {}

  record Photo(InputStream content, long length) {}
}
