package ro.upb.traveler.admin.identity;

import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ro.upb.traveler.admin.authentik.AuthentikClient;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.authentik.NotATouristException;

/**
 * Deletes the authentik identity of a tourist whose account the tourist backend erased (US-10,
 * AC-43). The tourist backend has no authentik token; this service account may delete any user, so
 * {@link AuthentikClient#findTouristByUuid} is the barrier: superusers, service accounts and
 * Traveler staff are never deleted. Idempotent.
 */
@Service
public class TouristIdentityService {

  private static final Logger log = LoggerFactory.getLogger(TouristIdentityService.class);

  private final AuthentikClient authentik;

  TouristIdentityService(AuthentikClient authentik) {
    this.authentik = authentik;
  }

  /**
   * @param subject the OIDC subject of the tourist: the uuid of the authentik user
   * @return true when a user was deleted, false when there was none (already deleted)
   * @throws IllegalArgumentException when the subject is not a uuid
   * @throws NotATouristException when the user is protected or staff
   * @throws ro.upb.traveler.admin.authentik.AuthentikException when authentik does not answer
   */
  public boolean delete(String subject) {
    String uuid = UUID.fromString(subject).toString();
    try {
      Optional<AuthentikUser> user = authentik.findTouristByUuid(uuid);
      if (user.isEmpty()) {
        return false;
      }
      authentik.deleteUser(user.get().pk());
      log.info("Deleted the authentik identity of an erased tourist");
      return true;
    } catch (NotATouristException e) {
      // Never log a name or an email: the uuid alone says which user was refused.
      log.warn("Refused to delete authentik user {}: {}", uuid, e.getBody().getProperties());
      throw e;
    }
  }
}
