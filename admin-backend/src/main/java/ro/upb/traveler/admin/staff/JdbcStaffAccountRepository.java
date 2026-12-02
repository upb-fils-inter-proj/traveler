package ro.upb.traveler.admin.staff;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStaffAccountRepository implements StaffAccountRepository {

  private static final String COLUMNS =
      "id, oidc_issuer, oidc_subject, email, role, status, partner_id, created_at, last_login_at";

  private static final RowMapper<StaffAccount> MAPPER = JdbcStaffAccountRepository::map;

  private final JdbcClient jdbc;

  JdbcStaffAccountRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<StaffAccount> findAll(boolean includeDeactivated) {
    String where = includeDeactivated ? "" : " where status = 'active'";
    return jdbc.sql("select " + COLUMNS + " from staff_users" + where + " order by email")
        .query(MAPPER)
        .list();
  }

  @Override
  public Optional<StaffAccount> findById(UUID id) {
    return jdbc.sql("select " + COLUMNS + " from staff_users where id = :id")
        .param("id", id)
        .query(MAPPER)
        .optional();
  }

  @Override
  public boolean existsByEmail(String email) {
    return jdbc.sql("select count(*) from staff_users where lower(email) = lower(:email)")
            .param("email", email)
            .query(Long.class)
            .single()
        > 0;
  }

  @Override
  public List<StaffAccount> findByPartner(UUID partnerId) {
    return jdbc.sql(
            "select " + COLUMNS + " from staff_users where partner_id = :partnerId order by email")
        .param("partnerId", partnerId)
        .query(MAPPER)
        .list();
  }

  @Override
  public StaffAccount insert(
      String issuer, String subject, String email, String role, UUID partnerId) {
    return jdbc.sql(
            "insert into staff_users (oidc_issuer, oidc_subject, email, role, partner_id)"
                + " values (:issuer, :subject, :email, :role, :partnerId) returning "
                + COLUMNS)
        .param("partnerId", partnerId)
        .param("issuer", issuer)
        .param("subject", subject)
        .param("email", email)
        .param("role", role)
        .query(MAPPER)
        .single();
  }

  @Override
  public void updateRole(UUID id, String role, UUID partnerId) {
    jdbc.sql("update staff_users set role = :role, partner_id = :partnerId where id = :id")
        .param("role", role)
        .param("partnerId", partnerId)
        .param("id", id)
        .update();
  }

  @Override
  public void updateStatus(UUID id, String status) {
    jdbc.sql("update staff_users set status = :status where id = :id")
        .param("status", status)
        .param("id", id)
        .update();
  }

  private static StaffAccount map(ResultSet rs, int row) throws SQLException {
    var lastLogin = rs.getTimestamp("last_login_at");
    return new StaffAccount(
        rs.getObject("id", UUID.class),
        rs.getString("oidc_issuer"),
        rs.getString("oidc_subject"),
        rs.getString("email"),
        rs.getString("role"),
        rs.getString("status"),
        rs.getObject("partner_id", UUID.class),
        rs.getTimestamp("created_at").toInstant(),
        lastLogin == null ? null : lastLogin.toInstant());
  }
}
