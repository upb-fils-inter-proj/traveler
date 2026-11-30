package ro.upb.traveler.admin.storage;

import java.util.Optional;

/**
 * Object storage of the attraction photos (WebP). Every method throws {@link
 * StorageUnavailableException} while the storage is not configured or cannot be reached.
 */
public interface PhotoStorage {

  void put(String key, byte[] webp);

  /** The object, or empty when there is none under this key. */
  Optional<byte[]> get(String key);

  void delete(String key);

  /**
   * Checks that the storage answers (used by the health monitor). Does nothing while the storage is
   * not configured.
   *
   * @throws StorageUnavailableException when the storage cannot be reached
   */
  default void ping() {}
}
