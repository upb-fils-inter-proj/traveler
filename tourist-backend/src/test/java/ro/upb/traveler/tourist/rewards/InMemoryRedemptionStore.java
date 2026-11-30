package ro.upb.traveler.tourist.rewards;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** A store and a voucher repository in memory that remember every write, in order. */
final class InMemoryRedemptionStore implements RedemptionStore, VoucherRepository {

  final Map<UUID, Integer> balances = new HashMap<>();
  final Map<String, Processed> processed = new HashMap<>();
  final Map<UUID, Voucher> vouchers = new HashMap<>();
  final List<String> writes = new ArrayList<>();
  final List<int[]> ledger = new ArrayList<>();
  final List<List<UUID>> outbox = new ArrayList<>();

  @Override
  public Optional<Integer> lockBalance(UUID userId) {
    writes.add("lock");
    return Optional.ofNullable(balances.get(userId));
  }

  @Override
  public int balance(UUID userId) {
    return balances.getOrDefault(userId, 0);
  }

  @Override
  public boolean debit(UUID userId, int points) {
    writes.add("debit");
    if (balances.get(userId) < points) {
      return false;
    }
    balances.merge(userId, -points, Integer::sum);
    return true;
  }

  @Override
  public void writeLedger(UUID userId, int delta, UUID voucherId) {
    writes.add("ledger");
    ledger.add(new int[] {delta});
  }

  @Override
  public void writeOutboxEvent(UUID rewardId, UUID partnerId, int points) {
    writes.add("outbox");
    outbox.add(List.of(rewardId, partnerId));
  }

  @Override
  public Optional<Processed> findProcessed(String key) {
    return Optional.ofNullable(processed.get(key));
  }

  @Override
  public void saveProcessed(String key, Processed value) {
    writes.add("processed");
    processed.put(key, value);
  }

  @Override
  public void insert(Voucher voucher) {
    writes.add("voucher");
    vouchers.put(voucher.id(), voucher);
  }

  @Override
  public Optional<Voucher> find(UUID userId, UUID voucherId) {
    return Optional.ofNullable(vouchers.get(voucherId)).filter(v -> v.userId().equals(userId));
  }

  @Override
  public List<Voucher> findByUser(UUID userId) {
    return vouchers.values().stream()
        .filter(v -> v.userId().equals(userId))
        .sorted(java.util.Comparator.comparing(Voucher::issuedAt).reversed())
        .toList();
  }

  /** Writes other than the lock, which changes nothing. */
  List<String> changes() {
    return writes.stream().filter(w -> !w.equals("lock")).toList();
  }

  @Override
  public Optional<Voucher> findByTokenHashForUpdate(byte[] tokenHash) {
    writes.add("lock-voucher");
    return vouchers.values().stream()
        .filter(v -> java.util.Arrays.equals(v.tokenHash(), tokenHash))
        .findFirst();
  }

  @Override
  public boolean markUsed(UUID voucherId, java.time.Instant usedAt) {
    Voucher v = vouchers.get(voucherId);
    if (v == null || v.usedAt() != null) {
      return false;
    }
    writes.add("used");
    vouchers.put(
        voucherId,
        new Voucher(
            v.id(),
            v.userId(),
            v.rewardId(),
            v.partnerId(),
            v.tokenHash(),
            v.pointsSpent(),
            v.issuedAt(),
            v.expiresAt(),
            usedAt,
            v.rewardTitle(),
            v.partnerName(),
            v.partnerAddress()));
    return true;
  }
}
