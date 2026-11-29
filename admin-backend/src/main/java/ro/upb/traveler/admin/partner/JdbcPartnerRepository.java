package ro.upb.traveler.admin.partner;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import ro.upb.traveler.admin.attraction.GeoPoint;

@Repository
class JdbcPartnerRepository implements PartnerRepository {

  private static final String SELECT =
      """
      select id, staff_user_id, store_name, address, ST_Y(location::geometry) as lat,
             ST_X(location::geometry) as lon, contact_email, status, created_at
      from partners
      """;

  private final JdbcClient jdbc;

  JdbcPartnerRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Partner> findAll(boolean includeDeactivated) {
    return jdbc.sql(
            SELECT + " where :includeDeactivated or status = 'active' order by store_name, id")
        .param("includeDeactivated", includeDeactivated)
        .query(JdbcPartnerRepository::map)
        .list();
  }

  @Override
  public Optional<Partner> findById(UUID id) {
    return jdbc.sql(SELECT + " where id = :id")
        .param("id", id)
        .query(JdbcPartnerRepository::map)
        .optional();
  }

  @Override
  public Optional<Partner> findByStaffUserId(UUID staffUserId) {
    return jdbc.sql(SELECT + " where staff_user_id = :staffUserId")
        .param("staffUserId", staffUserId)
        .query(JdbcPartnerRepository::map)
        .optional();
  }

  @Override
  public Partner insert(
      UUID staffUserId,
      String storeName,
      String address,
      GeoPoint location,
      String contactEmail,
      UUID createdBy) {
    UUID id = UUID.randomUUID();
    jdbc.sql(
            """
            insert into partners (id, staff_user_id, store_name, address, location,
                                  contact_email, created_by)
            values (:id, :staffUserId, :storeName, :address,
                    ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography,
                    :contactEmail, :createdBy)
            """)
        .param("id", id)
        .param("staffUserId", staffUserId)
        .param("storeName", storeName)
        .param("address", address)
        .param("lon", location.lon())
        .param("lat", location.lat())
        .param("contactEmail", contactEmail)
        .param("createdBy", createdBy)
        .update();
    return findById(id).orElseThrow();
  }

  @Override
  public void update(
      UUID id, String storeName, String address, GeoPoint location, String contactEmail) {
    jdbc.sql(
            """
            update partners
            set store_name = :storeName, address = :address,
                location = ST_SetSRID(ST_MakePoint(:lon, :lat), 4326)::geography,
                contact_email = :contactEmail
            where id = :id
            """)
        .param("id", id)
        .param("storeName", storeName)
        .param("address", address)
        .param("lon", location.lon())
        .param("lat", location.lat())
        .param("contactEmail", contactEmail)
        .update();
  }

  @Override
  public void updateStatus(UUID id, String status) {
    jdbc.sql("update partners set status = :status where id = :id")
        .param("id", id)
        .param("status", status)
        .update();
  }

  private static Partner map(ResultSet rs, int row) throws SQLException {
    return new Partner(
        rs.getObject("id", UUID.class),
        rs.getObject("staff_user_id", UUID.class),
        rs.getString("store_name"),
        rs.getString("address"),
        new GeoPoint(rs.getDouble("lat"), rs.getDouble("lon")),
        rs.getString("contact_email"),
        rs.getString("status"),
        rs.getTimestamp("created_at").toInstant());
  }
}
