package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStatisticsRepository implements StatisticsRepository {

  private final JdbcClient jdbc;

  JdbcStatisticsRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<StoreStatisticsResponse.RewardTotal> rewardTotals(
      UUID partnerId, LocalDate from, LocalDate to) {
    return jdbc.sql(
            """
            select s.reward_id, r.title, sum(s.redemptions)::int as redemptions,
                   sum(s.points_spent)::int as points_spent
            from stats_reward_daily s
            join rewards r on r.id = s.reward_id
            where s.partner_id = :partner and s.day between :from and :to
            group by s.reward_id, r.title
            order by redemptions desc, r.title, s.reward_id
            """)
        .param("partner", partnerId)
        .param("from", from)
        .param("to", to)
        .query((rs, row) ->
            new StoreStatisticsResponse.RewardTotal(
                rs.getObject("reward_id", UUID.class),
                rs.getString("title"),
                rs.getInt("redemptions"),
                rs.getInt("points_spent")))
        .list();
  }

  @Override
  public Map<LocalDate, Integer> redemptionsPerDay(UUID partnerId, LocalDate from, LocalDate to) {
    Map<LocalDate, Integer> days = new TreeMap<>();
    jdbc.sql(
            """
            select day, sum(redemptions)::int as redemptions
            from stats_reward_daily
            where partner_id = :partner and day between :from and :to
            group by day
            """)
        .param("partner", partnerId)
        .param("from", from)
        .param("to", to)
        .query((rs, row) -> {
          days.put(rs.getObject("day", LocalDate.class), rs.getInt("redemptions"));
          return null;
        })
        .list();
    return days;
  }
}
