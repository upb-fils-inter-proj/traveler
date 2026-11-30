package ro.upb.traveler.tourist.attractions;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The claims of a tourist (table progress). */
@Repository
class ClaimRepository {

  private final JdbcClient jdbc;

  ClaimRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * The attractions the user has a progress row for: scanned ones and danger awards, because
   * neither can be claimed again. One query.
   */
  Set<UUID> claimedAttractionIds(UUID userId) {
    return new HashSet<>(
        jdbc.sql("select attraction_id from progress where user_id = :user")
            .param("user", userId)
            .query(UUID.class)
            .list());
  }
}
