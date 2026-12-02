package ro.upb.traveler.admin.authentik;

import java.util.Map;
import java.util.Optional;

/**
 * The part of the authentik admin API (REST, /api/v3) that staff management uses. Every method
 * throws {@link AuthentikException} when authentik does not answer or refuses the call.
 */
public interface AuthentikClient {

  /**
   * A user whose username or email is exactly this value. Every lookup returns Traveler staff only
   * (see {@link AuthentikUser#requireTravelerStaff()}), so the calls below by pk only ever reach
   * staff.
   *
   * @throws NotStaffAccountException when the user exists but is not a Traveler staff user
   */
  Optional<AuthentikUser> findByEmailOrUsername(String email);

  /**
   * @throws NotStaffAccountException when the user exists but is not a Traveler staff user
   */
  Optional<AuthentikUser> findByUuid(String uuid);

  /**
   * A tourist's identity by its uuid (the OIDC subject of the app). Empty when there is no such
   * user.
   *
   * @throws NotATouristException when the user is a superuser, a service account or Traveler staff
   */
  Optional<AuthentikUser> findTouristByUuid(String uuid);

  /**
   * Deletes a user for good. Only called with a user returned by {@link #findTouristByUuid}. A user
   * that is already gone is not an error.
   */
  void deleteUser(int pk);

  /**
   * Creates an active user (username = email, path users/traveler-staff).
   *
   * @throws AuthentikConflictException when authentik rejects the data, e.g. the user exists
   */
  AuthentikUser createUser(String email, String name);

  void setActive(int pk, boolean active);

  /** Display names of the members of the two staff groups, by user uuid. */
  Map<String, String> namesOfStaff();

  void addToGroup(int pk, String groupName);

  void removeFromGroup(int pk, String groupName);

  /** Checks that the API answers (health monitor). Does nothing while it is not configured. */
  default void ping() {}

  /** A new one-time recovery link that opens in the browser of the staff member. */
  String createRecoveryLink(int pk);
}
