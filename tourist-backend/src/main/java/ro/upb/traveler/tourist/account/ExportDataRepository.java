package ro.upb.traveler.tourist.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import ro.upb.traveler.tourist.account.ExportData.Account;
import ro.upb.traveler.tourist.account.ExportData.Claim;
import ro.upb.traveler.tourist.account.ExportData.DeviceToken;
import ro.upb.traveler.tourist.account.ExportData.LedgerEntry;
import ro.upb.traveler.tourist.account.ExportData.Location;
import ro.upb.traveler.tourist.account.ExportData.Profile;
import ro.upb.traveler.tourist.account.ExportData.Route;
import ro.upb.traveler.tourist.account.ExportData.Stop;
import ro.upb.traveler.tourist.account.ExportData.Voucher;

/** Reads the rows of one tourist for the data export. Reads only what the export lists. */
@Repository
class ExportDataRepository {

  private final JdbcClient jdbc;

  ExportDataRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * @param locationsSince only locations recorded at or after this time are read
   * @throws IllegalStateException when the account does not exist (anymore)
   */
  ExportData load(UUID userId, Instant locationsSince) {
    Account account =
        jdbc.sql("select id, status, created_at, last_login_at from app_users where id = :id")
            .param("id", userId)
            .query((rs, n) ->
                new Account(
                    rs.getObject("id", UUID.class),
                    rs.getString("status"),
                    instant(rs, "created_at"),
                    instant(rs, "last_login_at")))
            .optional()
            .orElseThrow(() -> new IllegalStateException("The account does not exist"));
    Profile profile =
        jdbc.sql(
                """
                select first_name, last_name, phone_e164, phone_verified_at, age_confirmed_at,
                       language, points_balance
                from user_profiles where user_id = :id
                """)
            .param("id", userId)
            .query((rs, n) ->
                new Profile(
                    rs.getString("first_name"),
                    rs.getString("last_name"),
                    rs.getString("phone_e164"),
                    instant(rs, "phone_verified_at"),
                    instant(rs, "age_confirmed_at"),
                    rs.getString("language"),
                    rs.getInt("points_balance")))
            .optional()
            .orElse(null);
    List<LedgerEntry> ledger =
        jdbc.sql(
                """
                select delta, reason, attraction_id, route_id, voucher_id, created_at
                from points_ledger where user_id = :id order by created_at, id
                """)
            .param("id", userId)
            .query((rs, n) ->
                new LedgerEntry(
                    rs.getInt("delta"),
                    rs.getString("reason"),
                    rs.getObject("attraction_id", UUID.class),
                    rs.getObject("route_id", UUID.class),
                    rs.getObject("voucher_id", UUID.class),
                    instant(rs, "created_at")))
            .list();
    List<Claim> claims =
        jdbc.sql(
                """
                select attraction_id, claimed_at, points_awarded, source, distance_m
                from progress where user_id = :id order by claimed_at
                """)
            .param("id", userId)
            .query((rs, n) -> {
              Float distance = rs.getObject("distance_m", Float.class);
              return new Claim(
                  rs.getObject("attraction_id", UUID.class),
                  instant(rs, "claimed_at"),
                  rs.getInt("points_awarded"),
                  rs.getString("source"),
                  // Through the text, so that 12.3f does not become 12.300000190734863.
                  distance == null ? null : Double.valueOf(distance.toString()));
            })
            .list();
    List<Voucher> vouchers =
        jdbc.sql(
                """
                select id, reward_id, partner_id, reward_title, partner_name, partner_address,
                       points_spent, issued_at, expires_at, used_at
                from vouchers where user_id = :id order by issued_at
                """)
            .param("id", userId)
            .query((rs, n) ->
                new Voucher(
                    rs.getObject("id", UUID.class),
                    rs.getObject("reward_id", UUID.class),
                    rs.getObject("partner_id", UUID.class),
                    rs.getString("reward_title"),
                    rs.getString("partner_name"),
                    rs.getString("partner_address"),
                    rs.getInt("points_spent"),
                    instant(rs, "issued_at"),
                    instant(rs, "expires_at"),
                    instant(rs, "used_at")))
            .list();
    List<Location> locations =
        jdbc.sql(
                """
                select st_y(position::geometry) as lat, st_x(position::geometry) as lon,
                       accuracy_m, recorded_at
                from locations where user_id = :id and recorded_at >= :since
                order by recorded_at, id
                """)
            .param("id", userId)
            .param("since", OffsetDateTime.ofInstant(locationsSince, ZoneOffset.UTC))
            .query((rs, n) ->
                new Location(
                    rs.getDouble("lat"),
                    rs.getDouble("lon"),
                    rs.getDouble("accuracy_m"),
                    instant(rs, "recorded_at")))
            .list();
    List<DeviceToken> tokens =
        jdbc.sql(
                """
                select id, platform, token, created_at, last_used_at
                from device_tokens where user_id = :id order by created_at, id
                """)
            .param("id", userId)
            .query((rs, n) ->
                new DeviceToken(
                    rs.getObject("id", UUID.class),
                    rs.getString("platform"),
                    rs.getString("token"),
                    instant(rs, "created_at"),
                    instant(rs, "last_used_at")))
            .list();
    return new ExportData(
        account, profile, ledger, claims, routes(userId), vouchers, locations, tokens);
  }

  private List<Route> routes(UUID userId) {
    Map<UUID, List<Stop>> stops = new LinkedHashMap<>();
    jdbc.sql(
            """
            select s.route_id, s.position, s.attraction_id, s.pinned_name, s.pinned_points
            from route_stops s join routes r on r.id = s.route_id
            where r.user_id = :id order by s.route_id, s.position
            """)
        .param("id", userId)
        .query((rs, n) -> {
          stops
              .computeIfAbsent(rs.getObject("route_id", UUID.class), k -> new ArrayList<>())
              .add(
                  new Stop(
                      rs.getInt("position"),
                      rs.getObject("attraction_id", UUID.class),
                      rs.getString("pinned_name"),
                      rs.getInt("pinned_points")));
          return null;
        })
        .list();
    return jdbc.sql(
            """
            select id, target_minutes, status, route_date::text as route_date, bonus_points
            from routes where user_id = :id order by route_date, id
            """)
        .param("id", userId)
        .query((rs, n) -> {
          UUID id = rs.getObject("id", UUID.class);
          return new Route(
              id,
              rs.getInt("target_minutes"),
              rs.getString("status"),
              rs.getString("route_date"),
              rs.getObject("bonus_points", Integer.class),
              stops.getOrDefault(id, List.of()));
        })
        .list();
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
