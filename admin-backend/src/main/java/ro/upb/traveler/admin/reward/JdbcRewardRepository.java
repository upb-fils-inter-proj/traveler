package ro.upb.traveler.admin.reward;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ro.upb.traveler.admin.attraction.GeoPoint;

@Repository
class JdbcRewardRepository implements RewardRepository {

  private static final String REWARD_COLUMNS =
      """
      r.id, r.title, r.description, r.point_cost, r.voucher_valid_days, r.available_from,
      r.available_until, r.active, r.version, r.created_at, r.updated_at
      """;

  private static final String ASSIGNMENT_COLUMNS =
      """
      a.reward_id, a.partner_id, p.store_name, p.status as partner_status,
      a.status as assignment_status, a.removal_reason, a.removed_at, a.removed_by
      """;

  private final JdbcClient jdbc;

  JdbcRewardRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public long nextVersion() {
    // Held until the transaction ends, so versions are committed in the order they are taken.
    jdbc.sql("select pg_advisory_xact_lock(hashtext('reward_version_seq'))")
        .query((rs, row) -> true)
        .list();
    return jdbc.sql("select nextval('reward_version_seq')").query(Long.class).single();
  }

  @Override
  public Optional<Reward> findById(UUID id) {
    return jdbc.sql("select " + REWARD_COLUMNS + " from rewards r where r.id = :id")
        .param("id", id)
        .query(JdbcRewardRepository::mapReward)
        .optional();
  }

  @Override
  public Optional<Reward> findByIdForUpdate(UUID id) {
    return jdbc.sql("select " + REWARD_COLUMNS + " from rewards r where r.id = :id for update")
        .param("id", id)
        .query(JdbcRewardRepository::mapReward)
        .optional();
  }

  @Override
  public List<Reward> findAll(boolean includeDeactivated) {
    return jdbc.sql(
            "select "
                + REWARD_COLUMNS
                + " from rewards r where :includeDeactivated or r.active order by r.title, r.id")
        .param("includeDeactivated", includeDeactivated)
        .query(JdbcRewardRepository::mapReward)
        .list();
  }

  @Override
  public void insert(Reward reward, UUID createdBy) {
    jdbc.sql(
            """
            insert into rewards (id, title, description, point_cost, voucher_valid_days,
                                 available_from, available_until, active, version, created_by)
            values (:id, :title, :description, :pointCost, :voucherValidDays,
                    :availableFrom, :availableUntil, :active, :version, :createdBy)
            """)
        .param("id", reward.id())
        .param("title", reward.title())
        .param("description", reward.description())
        .param("pointCost", reward.pointCost())
        .param("voucherValidDays", reward.voucherValidDays())
        .param("availableFrom", timestamp(reward.availableFrom()))
        .param("availableUntil", timestamp(reward.availableUntil()))
        .param("active", reward.active())
        .param("version", reward.version())
        .param("createdBy", createdBy)
        .update();
  }

  @Override
  public void update(Reward reward) {
    jdbc.sql(
            """
            update rewards
            set title = :title, description = :description, point_cost = :pointCost,
                voucher_valid_days = :voucherValidDays, available_from = :availableFrom,
                available_until = :availableUntil, active = :active, version = :version,
                updated_at = now()
            where id = :id
            """)
        .param("id", reward.id())
        .param("title", reward.title())
        .param("description", reward.description())
        .param("pointCost", reward.pointCost())
        .param("voucherValidDays", reward.voucherValidDays())
        .param("availableFrom", timestamp(reward.availableFrom()))
        .param("availableUntil", timestamp(reward.availableUntil()))
        .param("active", reward.active())
        .param("version", reward.version())
        .update();
  }

  @Override
  public Map<UUID, List<Assignment>> assignmentsOf(Collection<UUID> rewardIds) {
    Map<UUID, List<Assignment>> byReward = new LinkedHashMap<>();
    if (rewardIds.isEmpty()) {
      return byReward;
    }
    jdbc.sql(
            "select "
                + ASSIGNMENT_COLUMNS
                + " from reward_assignments a join partners p on p.id = a.partner_id"
                + " where a.reward_id in (:ids) order by p.store_name, p.id")
        .param("ids", rewardIds)
        .query(JdbcRewardRepository::mapAssignment)
        .list()
        .forEach(
            a -> byReward.computeIfAbsent(a.rewardId(), k -> new java.util.ArrayList<>()).add(a));
    return byReward;
  }

  @Override
  public Optional<Assignment> findAssignment(UUID rewardId, UUID partnerId) {
    return jdbc.sql(
            "select "
                + ASSIGNMENT_COLUMNS
                + " from reward_assignments a join partners p on p.id = a.partner_id"
                + " where a.reward_id = :rewardId and a.partner_id = :partnerId")
        .param("rewardId", rewardId)
        .param("partnerId", partnerId)
        .query(JdbcRewardRepository::mapAssignment)
        .optional();
  }

  @Override
  public void assign(UUID rewardId, UUID partnerId) {
    jdbc.sql(
            """
            insert into reward_assignments (reward_id, partner_id, status)
            values (:rewardId, :partnerId, 'active')
            on conflict (reward_id, partner_id) do update
            set status = 'active', removal_reason = null, removed_at = null, removed_by = null
            """)
        .param("rewardId", rewardId)
        .param("partnerId", partnerId)
        .update();
  }

  @Override
  public void markRemoved(UUID rewardId, UUID partnerId, String reason, UUID removedBy) {
    jdbc.sql(
            """
            update reward_assignments
            set status = 'removed', removal_reason = :reason, removed_at = now(),
                removed_by = :removedBy
            where reward_id = :rewardId and partner_id = :partnerId
            """)
        .param("rewardId", rewardId)
        .param("partnerId", partnerId)
        .param("reason", reason)
        .param("removedBy", removedBy)
        .update();
  }

  @Override
  public List<Removal> findRemovals(UUID partnerId, UUID rewardId) {
    return jdbc.sql(
            """
            select a.reward_id, r.title, a.partner_id, p.store_name, a.removal_reason,
                   a.removed_at, a.removed_by
            from reward_assignments a
            join rewards r on r.id = a.reward_id
            join partners p on p.id = a.partner_id
            where a.status = 'removed'
              and (cast(:partnerId as uuid) is null or a.partner_id = cast(:partnerId as uuid))
              and (cast(:rewardId as uuid) is null or a.reward_id = cast(:rewardId as uuid))
            order by a.removed_at desc, a.reward_id, a.partner_id
            """)
        .param("partnerId", partnerId)
        .param("rewardId", rewardId)
        .query((rs, row) ->
            new Removal(
                rs.getObject("reward_id", UUID.class),
                rs.getString("title"),
                rs.getObject("partner_id", UUID.class),
                rs.getString("store_name"),
                rs.getString("removal_reason"),
                instant(rs.getTimestamp("removed_at")),
                rs.getObject("removed_by", UUID.class)))
        .list();
  }

  @Override
  public List<StoreReward> findForPartner(UUID partnerId) {
    return jdbc.sql(
            "select "
                + REWARD_COLUMNS
                + ", "
                + ASSIGNMENT_COLUMNS
                + " from reward_assignments a"
                + " join rewards r on r.id = a.reward_id"
                + " join partners p on p.id = a.partner_id"
                + " where a.partner_id = :partnerId order by r.title, r.id")
        .param("partnerId", partnerId)
        .query((rs, row) -> new StoreReward(mapReward(rs, row), mapAssignment(rs, row)))
        .list();
  }

  @Override
  public void bumpForPartner(UUID partnerId, long version) {
    jdbc.sql(
            """
            update rewards set version = :version, updated_at = now()
            where id in (select reward_id from reward_assignments
                         where partner_id = :partnerId and status = 'active')
            """)
        .param("version", version)
        .param("partnerId", partnerId)
        .update();
  }

  /** Both queries see the same snapshot, so the version matches the rewards returned. */
  @Override
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public ChangedRewards findChangedSince(long since) {
    long version =
        jdbc.sql("select coalesce(max(version), 0) from rewards").query(Long.class).single();
    List<Reward> changed =
        jdbc.sql(
                "select "
                    + REWARD_COLUMNS
                    + " from rewards r where r.version > :since order by r.version, r.id")
            .param("since", since)
            .query(JdbcRewardRepository::mapReward)
            .list();
    Map<UUID, List<RewardLocation>> locations = new LinkedHashMap<>();
    if (!changed.isEmpty()) {
      jdbc.sql(
              """
              select a.reward_id, p.id as partner_id, p.store_name, p.address,
                     ST_Y(p.location::geometry) as lat, ST_X(p.location::geometry) as lon
              from reward_assignments a
              join partners p on p.id = a.partner_id
              where a.status = 'active' and p.status = 'active' and a.reward_id in (:ids)
              order by p.store_name, p.id
              """)
          .param("ids", changed.stream().map(Reward::id).toList())
          .query((rs, row) ->
              Map.entry(
                  rs.getObject("reward_id", UUID.class),
                  new RewardLocation(
                      rs.getObject("partner_id", UUID.class),
                      rs.getString("store_name"),
                      rs.getString("address"),
                      new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")))))
          .list()
          .forEach(e ->
              locations
                  .computeIfAbsent(e.getKey(), k -> new java.util.ArrayList<>())
                  .add(e.getValue()));
    }
    return new ChangedRewards(
        version,
        changed.stream()
            .sorted(Comparator.comparingLong(Reward::version))
            .map(
                r -> new ChangedRewards.WithLocations(r, locations.getOrDefault(r.id(), List.of())))
            .toList());
  }

  private static Timestamp timestamp(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }

  private static Instant instant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  private static Reward mapReward(ResultSet rs, int row) throws SQLException {
    return new Reward(
        rs.getObject("id", UUID.class),
        rs.getString("title"),
        rs.getString("description"),
        rs.getInt("point_cost"),
        rs.getInt("voucher_valid_days"),
        instant(rs.getTimestamp("available_from")),
        instant(rs.getTimestamp("available_until")),
        rs.getBoolean("active"),
        rs.getLong("version"),
        instant(rs.getTimestamp("created_at")),
        instant(rs.getTimestamp("updated_at")));
  }

  private static Assignment mapAssignment(ResultSet rs, int row) throws SQLException {
    return new Assignment(
        rs.getObject("reward_id", UUID.class),
        rs.getObject("partner_id", UUID.class),
        rs.getString("store_name"),
        rs.getString("partner_status"),
        rs.getString("assignment_status"),
        rs.getString("removal_reason"),
        instant(rs.getTimestamp("removed_at")),
        rs.getObject("removed_by", UUID.class));
  }
}
