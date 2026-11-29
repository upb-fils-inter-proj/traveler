package ro.upb.traveler.tourist.rewards;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcRedemptionStore implements RedemptionStore {

  private final JdbcClient jdbc;

  JdbcRedemptionStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Integer> lockBalance(UUID userId) {
    return jdbc.sql("select points_balance from user_profiles where user_id = :user for update")
        .param("user", userId)
        .query(Integer.class)
        .optional();
  }

  @Override
  public int balance(UUID userId) {
    return jdbc.sql("select points_balance from user_profiles where user_id = :user")
        .param("user", userId)
        .query(Integer.class)
        .optional()
        .orElse(0);
  }

  @Override
  public boolean debit(UUID userId, int points) {
    return jdbc.sql(
                """
                update user_profiles set points_balance = points_balance - :points
                where user_id = :user and points_balance >= :points
                """)
            .param("points", points)
            .param("user", userId)
            .update()
        == 1;
  }

  @Override
  public void writeLedger(UUID userId, int delta, UUID voucherId) {
    jdbc.sql(
            """
            insert into points_ledger (user_id, delta, reason, voucher_id)
            values (:user, :delta, 'redemption', :voucher)
            """)
        .param("user", userId)
        .param("delta", delta)
        .param("voucher", voucherId)
        .update();
  }

  @Override
  public void writeOutboxEvent(UUID rewardId, UUID partnerId, int points) {
    // Anonymous: no user id, no voucher id. The sender wraps it with event_id and created_at.
    jdbc.sql(
            """
            insert into outbox_events (type, payload)
            values ('redemption', jsonb_build_object(
                'rewardId', cast(:reward as text),
                'partnerId', cast(:partner as text),
                'points', cast(:points as integer)))
            """)
        .param("reward", rewardId.toString())
        .param("partner", partnerId.toString())
        .param("points", points)
        .update();
  }

  @Override
  public Optional<Processed> findProcessed(String key) {
    return jdbc.sql(
            """
            select response ->> 'voucherId' as voucher_id, response ->> 'rewardId' as reward_id
            from processed_requests where idempotency_key = :key
            """)
        .param("key", key)
        .query((rs, row) ->
            new Processed(
                UUID.fromString(rs.getString("voucher_id")),
                UUID.fromString(rs.getString("reward_id"))))
        .optional();
  }

  @Override
  public void saveProcessed(String key, Processed processed) {
    // The token is not stored: a retry builds it again from the voucher.
    jdbc.sql(
            """
            insert into processed_requests (idempotency_key, response)
            values (:key, jsonb_build_object(
                'voucherId', cast(:voucher as text), 'rewardId', cast(:reward as text)))
            on conflict (idempotency_key) do nothing
            """)
        .param("key", key)
        .param("voucher", processed.voucherId().toString())
        .param("reward", processed.rewardId().toString())
        .update();
  }
}
