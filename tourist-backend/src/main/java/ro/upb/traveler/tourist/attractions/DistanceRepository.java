package ro.upb.traveler.tourist.attractions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Distances with PostGIS: {@code ST_Distance} on geography, in meters over the WGS 84 spheroid. The
 * check-in uses the same function for its 50 m rule.
 */
@Repository
class DistanceRepository {

  // The attractions go in as three PostgreSQL array literals, so one query measures them all.
  private static final String SQL =
      """
      select p.id,
             ST_Distance(
                 ST_SetSRID(ST_MakePoint(p.lon, p.lat), 4326)::geography,
                 ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography) as distance_m
      from unnest(cast(:ids as uuid[]), cast(:lats as float8[]), cast(:lons as float8[]))
           as p(id, lat, lon)
      """;

  private final JdbcClient jdbc;

  DistanceRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** The distance in meters from {@code origin} to each attraction, in one query. */
  Map<UUID, Double> distances(Coordinates origin, List<CatalogAttraction> attractions) {
    Map<UUID, Double> result = new HashMap<>();
    if (attractions.isEmpty()) {
      return result;
    }
    jdbc.sql(SQL)
        .param("lon", origin.lon())
        .param("lat", origin.lat())
        .param("ids", literal(attractions, a -> a.id().toString()))
        .param("lats", literal(attractions, a -> Double.toString(a.lat())))
        .param("lons", literal(attractions, a -> Double.toString(a.lon())))
        .query((rs, row) -> result.put(rs.getObject("id", UUID.class), rs.getDouble("distance_m")))
        .list();
    return result;
  }

  private static String literal(
      List<CatalogAttraction> attractions,
      java.util.function.Function<CatalogAttraction, String> f) {
    return attractions.stream().map(f).collect(Collectors.joining(",", "{", "}"));
  }
}
