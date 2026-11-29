package ro.upb.traveler.admin.inbox;

import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcInboxRepository implements InboxRepository {

  private final JdbcClient jdbc;

  JdbcInboxRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean record(UUID eventId, String type) {
    // Two batches with the same id at the same time: the second waits for the first to
    // commit and then does nothing.
    return jdbc.sql(
                """
                insert into inbox_events (event_id, type)
                values (:id, :type)
                on conflict (event_id) do nothing
                """)
            .param("id", eventId)
            .param("type", type)
            .update()
        == 1;
  }

  @Override
  public boolean addClaim(UUID attractionId, LocalDate day) {
    return jdbc.sql(
                """
                insert into stats_attraction_daily (attraction_id, day, claims)
                select a.id, :day, 1 from attractions a where a.id = :attraction
                on conflict (attraction_id, day)
                do update set claims = stats_attraction_daily.claims + 1
                """)
            .param("attraction", attractionId)
            .param("day", day)
            .update()
        == 1;
  }

  @Override
  public int addRouteInclusions(Collection<UUID> attractionIds, LocalDate day) {
    if (attractionIds.isEmpty()) {
      return 0;
    }
    // Rows are taken in id order, so two batches cannot wait for each other.
    return jdbc.sql(
            """
            insert into stats_attraction_daily (attraction_id, day, route_inclusions)
            select a.id, :day, 1 from attractions a where a.id in (:ids) order by a.id
            on conflict (attraction_id, day)
            do update set route_inclusions = stats_attraction_daily.route_inclusions + 1
            """)
        .param("ids", attractionIds)
        .param("day", day)
        .update();
  }

  @Override
  public void addRoute(boolean completed, LocalDate day) {
    jdbc.sql(
            """
            insert into stats_routes_daily (day, generated, completed)
            values (:day, :generated, :completed)
            on conflict (day) do update set
              generated = stats_routes_daily.generated + :generated,
              completed = stats_routes_daily.completed + :completed
            """)
        .param("day", day)
        .param("generated", completed ? 0 : 1)
        .param("completed", completed ? 1 : 0)
        .update();
  }

  @Override
  public boolean addRedemption(UUID rewardId, UUID partnerId, int points, LocalDate day) {
    return jdbc.sql(
                """
                insert into stats_reward_daily (reward_id, partner_id, day, redemptions, points_spent)
                select r.id, p.id, :day, 1, :points
                from rewards r, partners p where r.id = :reward and p.id = :partner
                on conflict (reward_id, partner_id, day)
                do update set
                  redemptions = stats_reward_daily.redemptions + 1,
                  points_spent = stats_reward_daily.points_spent + :points
                """)
            .param("reward", rewardId)
            .param("partner", partnerId)
            .param("points", points)
            .param("day", day)
            .update()
        == 1;
  }
}
