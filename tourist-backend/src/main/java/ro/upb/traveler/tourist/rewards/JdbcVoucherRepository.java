package ro.upb.traveler.tourist.rewards;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcVoucherRepository implements VoucherRepository {

  private static final String COLUMNS =
      """
      id, user_id, reward_id, partner_id, token_hash, points_spent, issued_at, expires_at, used_at,
      reward_title, partner_name, partner_address
      """;

  private final JdbcClient jdbc;

  JdbcVoucherRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Voucher voucher) {
    jdbc.sql(
            """
            insert into vouchers (id, user_id, reward_id, partner_id, token_hash, points_spent,
                                  issued_at, expires_at, reward_title, partner_name,
                                  partner_address)
            values (:id, :user, :reward, :partner, :hash, :points, :issued, :expires, :title,
                    :store, :address)
            """)
        .param("id", voucher.id())
        .param("user", voucher.userId())
        .param("reward", voucher.rewardId())
        .param("partner", voucher.partnerId())
        .param("hash", voucher.tokenHash())
        .param("points", voucher.pointsSpent())
        .param("issued", OffsetDateTime.ofInstant(voucher.issuedAt(), java.time.ZoneOffset.UTC))
        .param("expires", OffsetDateTime.ofInstant(voucher.expiresAt(), java.time.ZoneOffset.UTC))
        .param("title", voucher.rewardTitle())
        .param("store", voucher.partnerName())
        .param("address", voucher.partnerAddress())
        .update();
  }

  @Override
  public Optional<Voucher> find(UUID userId, UUID voucherId) {
    return jdbc.sql("select " + COLUMNS + " from vouchers where id = :id and user_id = :user")
        .param("id", voucherId)
        .param("user", userId)
        .query(JdbcVoucherRepository::map)
        .optional();
  }

  @Override
  public List<Voucher> findByUser(UUID userId) {
    return jdbc.sql(
            "select "
                + COLUMNS
                + " from vouchers where user_id = :user order by issued_at desc, id desc")
        .param("user", userId)
        .query(JdbcVoucherRepository::map)
        .list();
  }

  @Override
  public Optional<Voucher> findByTokenHashForUpdate(byte[] tokenHash) {
    return jdbc.sql("select " + COLUMNS + " from vouchers where token_hash = :hash for update")
        .param("hash", tokenHash)
        .query(JdbcVoucherRepository::map)
        .optional();
  }

  @Override
  public boolean markUsed(UUID voucherId, Instant usedAt) {
    return jdbc.sql("update vouchers set used_at = :at where id = :id and used_at is null")
            .param("at", OffsetDateTime.ofInstant(usedAt, java.time.ZoneOffset.UTC))
            .param("id", voucherId)
            .update()
        == 1;
  }

  private static Voucher map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
    OffsetDateTime usedAt = rs.getObject("used_at", OffsetDateTime.class);
    return new Voucher(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        rs.getObject("reward_id", UUID.class),
        rs.getObject("partner_id", UUID.class),
        rs.getBytes("token_hash"),
        rs.getInt("points_spent"),
        rs.getObject("issued_at", OffsetDateTime.class).toInstant(),
        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
        usedAt == null ? null : usedAt.toInstant(),
        rs.getString("reward_title"),
        rs.getString("partner_name"),
        rs.getString("partner_address"));
  }
}
