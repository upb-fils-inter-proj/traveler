package ro.upb.traveler.admin.testsupport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.dao.DataAccessResourceFailureException;
import ro.upb.traveler.admin.attraction.GeoPoint;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.reward.Assignment;
import ro.upb.traveler.admin.reward.ChangedRewards;
import ro.upb.traveler.admin.reward.Removal;
import ro.upb.traveler.admin.reward.Reward;
import ro.upb.traveler.admin.reward.RewardLocation;
import ro.upb.traveler.admin.reward.RewardRepository;

/**
 * Partners, rewards and assignments in memory, with one version counter like the database sequence.
 * {@link #failPartnerInserts} makes the store insert fail, as a broken database.
 */
public class InMemoryRewardStore {

  private record Row(
      UUID rewardId,
      UUID partnerId,
      String status,
      String reason,
      Instant removedAt,
      UUID removedBy) {}

  private final Map<UUID, Partner> partners = new LinkedHashMap<>();
  private final Map<UUID, Reward> rewards = new LinkedHashMap<>();
  private final List<Row> rows = new ArrayList<>();
  private final AtomicLong versions = new AtomicLong();
  private boolean failPartnerInserts;

  public void reset() {
    partners.clear();
    rewards.clear();
    rows.clear();
    versions.set(0);
    failPartnerInserts = false;
  }

  public void failPartnerInserts(boolean fail) {
    this.failPartnerInserts = fail;
  }

  public int partnerCount() {
    return partners.size();
  }

  /** A store added directly, active, with this id (the one in {@code StaffUser.partnerId}). */
  public Partner addPartner(UUID id, String storeName) {
    Partner partner =
        new Partner(
            id,
            storeName,
            "Strada 1",
            new GeoPoint(45.6, 25.6),
            "c@example.ro",
            Partner.ACTIVE,
            Instant.parse("2026-12-14T10:00:00Z"));
    partners.put(id, partner);
    return partner;
  }

  /** A reward added directly: active, offered at its own store, with the next version. */
  public Reward addReward(Partner owner, String title) {
    Reward reward =
        new Reward(
            UUID.randomUUID(),
            owner.id(),
            title,
            "Description of " + title,
            100,
            30,
            null,
            null,
            true,
            versions.incrementAndGet(),
            Instant.parse("2026-12-14T10:00:00Z"),
            Instant.parse("2026-12-14T10:00:00Z"));
    rewards.put(reward.id(), reward);
    rows.add(new Row(reward.id(), owner.id(), Assignment.ACTIVE, null, null, null));
    return reward;
  }

  /** Marks the reward as not offered at its store any more, as a deactivation does. */
  public void deactivate(Reward reward, String reason) {
    rewardRepository.markRemoved(reward.id(), reward.partnerId(), reason, null);
    rewards.put(reward.id(), reward.withActive(false).withVersion(versions.incrementAndGet()));
  }

  public final PartnerRepository partnerRepository = new Partners();
  public final RewardRepository rewardRepository = new Rewards();

  private class Partners implements PartnerRepository {

    @Override
    public List<Partner> findAll(boolean includeDeactivated) {
      return partners.values().stream()
          .filter(p -> includeDeactivated || p.active())
          .sorted(Comparator.comparing(Partner::storeName))
          .toList();
    }

    @Override
    public Optional<Partner> findById(UUID id) {
      return Optional.ofNullable(partners.get(id));
    }

    @Override
    public Partner insert(
        String storeName,
        String address,
        GeoPoint location,
        String contactEmail,
        UUID createdBy) {
      if (failPartnerInserts) {
        throw new DataAccessResourceFailureException("database is down");
      }
      Partner partner =
          new Partner(
              UUID.randomUUID(),
              storeName,
              address,
              location,
              contactEmail,
              Partner.ACTIVE,
              Instant.parse("2026-12-14T10:00:00Z"));
      partners.put(partner.id(), partner);
      return partner;
    }

    @Override
    public void update(
        UUID id, String storeName, String address, GeoPoint location, String contactEmail) {
      Partner p = partners.get(id);
      partners.put(
          id,
          new Partner(
              id,
              storeName,
              address,
              location,
              contactEmail,
              p.status(),
              p.createdAt()));
    }

    @Override
    public void updateStatus(UUID id, String status) {
      Partner p = partners.get(id);
      partners.put(
          id,
          new Partner(
              id,
              p.storeName(),
              p.address(),
              p.location(),
              p.contactEmail(),
              status,
              p.createdAt()));
    }
  }

  private class Rewards implements RewardRepository {

    @Override
    public long nextVersion() {
      return versions.incrementAndGet();
    }

    @Override
    public Optional<Reward> findById(UUID id) {
      return Optional.ofNullable(rewards.get(id));
    }

    @Override
    public Optional<Reward> findByIdForUpdate(UUID id) {
      return findById(id);
    }

    @Override
    public List<StoreReward> findAll(boolean includeDeactivated) {
      return rewards.values().stream()
          .filter(r -> includeDeactivated || r.active())
          .map(r -> new StoreReward(r, ownRow(r)))
          .toList();
    }

    private Assignment ownRow(Reward r) {
      return rows.stream()
          .filter(row -> row.rewardId().equals(r.id()) && row.partnerId().equals(r.partnerId()))
          .findFirst()
          .map(this::assignment)
          .orElseThrow();
    }

    @Override
    public void insert(Reward reward, UUID createdBy) {
      Instant now = Instant.parse("2026-12-14T10:00:00Z");
      put(new Row(reward.id(), reward.partnerId(), Assignment.ACTIVE, null, null, null));
      rewards.put(
          reward.id(),
          new Reward(
              reward.id(),
              reward.partnerId(),
              reward.title(),
              reward.description(),
              reward.pointCost(),
              reward.voucherValidDays(),
              reward.availableFrom(),
              reward.availableUntil(),
              reward.active(),
              reward.version(),
              now,
              now));
    }

    @Override
    public void update(Reward reward) {
      rewards.put(reward.id(), reward);
    }

    private Assignment assignment(Row row) {
      Partner p = partners.get(row.partnerId());
      return new Assignment(
          row.rewardId(),
          row.partnerId(),
          p.storeName(),
          p.status(),
          row.status(),
          row.reason(),
          row.removedAt(),
          row.removedBy());
    }

    @Override
    public Optional<Assignment> findAssignment(UUID rewardId, UUID partnerId) {
      return rows.stream()
          .filter(r -> r.rewardId().equals(rewardId) && r.partnerId().equals(partnerId))
          .findFirst()
          .map(this::assignment);
    }

    private void put(Row row) {
      rows.removeIf(
          r -> r.rewardId().equals(row.rewardId()) && r.partnerId().equals(row.partnerId()));
      rows.add(row);
    }

    @Override
    public void markRemoved(UUID rewardId, UUID partnerId, String reason, UUID removedBy) {
      put(
          new Row(
              rewardId,
              partnerId,
              Assignment.REMOVED,
              reason,
              Instant.parse("2026-12-15T09:00:00Z").plusSeconds(rows.size()),
              removedBy));
    }

    @Override
    public List<Removal> findRemovals(UUID partnerId, UUID rewardId) {
      return rows.stream()
          .filter(r -> Assignment.REMOVED.equals(r.status()))
          .filter(r -> partnerId == null || r.partnerId().equals(partnerId))
          .filter(r -> rewardId == null || r.rewardId().equals(rewardId))
          .sorted(Comparator.comparing(Row::removedAt).reversed())
          .map(r ->
              new Removal(
                  r.rewardId(),
                  rewards.get(r.rewardId()).title(),
                  r.partnerId(),
                  partners.get(r.partnerId()).storeName(),
                  r.reason(),
                  r.removedAt(),
                  r.removedBy()))
          .toList();
    }

    @Override
    public List<StoreReward> findForPartner(UUID partnerId) {
      return rows.stream()
          .filter(r -> r.partnerId().equals(partnerId))
          .filter(r -> rewards.get(r.rewardId()).partnerId().equals(partnerId))
          .map(r -> new StoreReward(rewards.get(r.rewardId()), assignment(r)))
          .toList();
    }

    @Override
    public void bumpForPartner(UUID partnerId, long version) {
      rows.stream()
          .filter(r -> r.partnerId().equals(partnerId) && Assignment.ACTIVE.equals(r.status()))
          .forEach(r -> rewards.put(r.rewardId(), rewards.get(r.rewardId()).withVersion(version)));
    }

    @Override
    public ChangedRewards findChangedSince(long since) {
      long version = rewards.values().stream().mapToLong(Reward::version).max().orElse(0);
      return new ChangedRewards(
          version,
          rewards.values().stream()
              .filter(r -> r.version() > since)
              .sorted(Comparator.comparingLong(Reward::version))
              .map(r -> new ChangedRewards.WithLocations(r, locationsOf(r.id())))
              .toList());
    }

    private List<RewardLocation> locationsOf(UUID rewardId) {
      return rows.stream()
          .filter(r -> r.rewardId().equals(rewardId) && Assignment.ACTIVE.equals(r.status()))
          .map(r -> partners.get(r.partnerId()))
          .filter(Partner::active)
          .sorted(Comparator.comparing(Partner::storeName))
          .map(p -> new RewardLocation(p.id(), p.storeName(), p.address(), p.location()))
          .toList();
    }
  }
}
