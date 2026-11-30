package ro.upb.traveler.admin.statistics;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
class JdbcStatisticsRepository implements StatisticsRepository {

  private final JdbcClient jdbc;

  JdbcStatisticsRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean attractionExists(UUID attractionId) {
    return jdbc.sql("select exists (select 1 from attractions where id = :id)")
        .param("id", attractionId)
        .query(Boolean.class)
        .single();
  }

  @Override
  public List<AttractionTotals> attractionTotals(UUID attractionId, LocalDate from, LocalDate to) {
    boolean one = attractionId != null;
    String sql =
        """
        select a.id, coalesce(en.name, ro.name, '') as name,
               coalesce(sum(s.claims), 0) as claims,
               coalesce(sum(s.route_inclusions), 0) as route_inclusions
        from attractions a
        left join attraction_translations en on en.attraction_id = a.id and en.lang = 'en'
        left join attraction_translations ro on ro.attraction_id = a.id and ro.lang = 'ro'
        left join stats_attraction_daily s
               on s.attraction_id = a.id and s.day between :from and :to
        """
            + (one ? "where a.id = :attraction\n" : "")
            + """
            group by a.id, en.name, ro.name
            """
            + (one
                ? ""
                : """
                having a.status <> 'removed'
                    or coalesce(sum(s.claims), 0) + coalesce(sum(s.route_inclusions), 0) > 0
                """)
            + "order by lower(coalesce(en.name, ro.name, '')), a.id";
    JdbcClient.StatementSpec spec = jdbc.sql(sql).param("from", from).param("to", to);
    if (one) {
      spec = spec.param("attraction", attractionId);
    }
    return spec.query((rs, row) ->
            new AttractionTotals(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getLong("claims"),
                rs.getLong("route_inclusions")))
        .list();
  }

  @Override
  public List<AttractionDay> attractionDays(UUID attractionId, LocalDate from, LocalDate to) {
    String sql =
        """
        select day, sum(claims) as claims, sum(route_inclusions) as route_inclusions
        from stats_attraction_daily
        where day between :from and :to
        """
            + (attractionId != null ? "and attraction_id = :attraction\n" : "")
            + "group by day order by day";
    JdbcClient.StatementSpec spec = jdbc.sql(sql).param("from", from).param("to", to);
    if (attractionId != null) {
      spec = spec.param("attraction", attractionId);
    }
    return spec.query((rs, row) ->
            new AttractionDay(
                rs.getObject("day", LocalDate.class),
                rs.getLong("claims"),
                rs.getLong("route_inclusions")))
        .list();
  }

  @Override
  public List<RedemptionDay> redemptionDays(LocalDate from, LocalDate to) {
    return jdbc.sql(
            """
            select day, sum(redemptions) as redemptions, sum(points_spent) as points_spent
            from stats_reward_daily
            where day between :from and :to
            group by day order by day
            """)
        .param("from", from)
        .param("to", to)
        .query((rs, row) ->
            new RedemptionDay(
                rs.getObject("day", LocalDate.class),
                rs.getLong("redemptions"),
                rs.getLong("points_spent")))
        .list();
  }

  @Override
  public List<RouteDay> routeDays(LocalDate from, LocalDate to) {
    return jdbc.sql(
            """
            select day, generated, completed from stats_routes_daily
            where day between :from and :to order by day
            """)
        .param("from", from)
        .param("to", to)
        .query((rs, row) ->
            new RouteDay(
                rs.getObject("day", LocalDate.class),
                rs.getLong("generated"),
                rs.getLong("completed")))
        .list();
  }

  @Override
  public List<RewardTotals> rewardTotals(LocalDate from, LocalDate to) {
    return jdbc.sql(
            """
            select r.id as reward_id, r.title, p.id as partner_id, p.store_name,
                   sum(s.redemptions) as redemptions, sum(s.points_spent) as points_spent
            from stats_reward_daily s
            join rewards r on r.id = s.reward_id
            join partners p on p.id = s.partner_id
            where s.day between :from and :to
            group by r.id, r.title, p.id, p.store_name
            order by redemptions desc, r.title, p.store_name, r.id, p.id
            """)
        .param("from", from)
        .param("to", to)
        .query((rs, row) ->
            new RewardTotals(
                rs.getObject("reward_id", UUID.class),
                rs.getString("title"),
                rs.getObject("partner_id", UUID.class),
                rs.getString("store_name"),
                rs.getLong("redemptions"),
                rs.getLong("points_spent")))
        .list();
  }

  @Override
  public List<StoreStatisticsResponse.RewardTotal> storeRewardTotals(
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
  public Map<LocalDate, Integer> storeRedemptionsPerDay(
      UUID partnerId, LocalDate from, LocalDate to) {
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
