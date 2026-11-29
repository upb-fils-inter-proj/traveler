package ro.upb.traveler.tourist.account;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** An object storage in memory, for tests. {@link #fail()} makes every call fail like an outage. */
class InMemoryExportStorage implements ExportStorage {

  final Map<String, byte[]> files = new ConcurrentHashMap<>();
  private volatile boolean down;

  void fail() {
    down = true;
  }

  void recover() {
    down = false;
  }

  private void check() {
    if (down) {
      throw new ExportStorageUnavailableException(null);
    }
  }

  @Override
  public void put(String key, byte[] content) {
    check();
    files.put(key, content);
  }

  @Override
  public Optional<Stored> open(String key) {
    check();
    byte[] content = files.get(key);
    return content == null
        ? Optional.empty()
        : Optional.of(new Stored(new ByteArrayInputStream(content), content.length));
  }

  @Override
  public void delete(String key) {
    check();
    files.remove(key);
  }

  @Override
  public void deletePrefix(String prefix) {
    check();
    files.keySet().removeIf(key -> key.startsWith(prefix));
  }
}
