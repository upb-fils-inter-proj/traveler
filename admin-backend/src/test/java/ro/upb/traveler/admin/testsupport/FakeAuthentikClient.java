package ro.upb.traveler.admin.testsupport;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import ro.upb.traveler.admin.authentik.AuthentikClient;
import ro.upb.traveler.admin.authentik.AuthentikConflictException;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.authentik.AuthentikUser;

/** authentik in memory: users, group membership and a log of the calls that changed something. */
public class FakeAuthentikClient implements AuthentikClient {

  private final Map<Integer, AuthentikUser> users = new LinkedHashMap<>();
  private final Map<Integer, Set<String>> groups = new HashMap<>();
  private final List<String> changes = new ArrayList<>();
  private int nextPk = 100;
  private boolean down;
  private String failOnChange;

  public void reset() {
    users.clear();
    groups.clear();
    changes.clear();
    nextPk = 100;
    down = false;
    failOnChange = null;
  }

  /** Every call throws AuthentikException, as when authentik does not answer. */
  public void setDown(boolean down) {
    this.down = down;
  }

  /** The next call of this kind (e.g. "createRecoveryLink") throws AuthentikException. */
  public void failOn(String call) {
    this.failOnChange = call;
  }

  public AuthentikUser seed(String email, String name, String group) {
    AuthentikUser user = newUser(email, name);
    groups.computeIfAbsent(user.pk(), k -> new HashSet<>()).add(group);
    return user;
  }

  /** A user authentik protects: superuser or service account (type "service_account"). */
  public AuthentikUser seedProtected(String email, boolean superuser, String type) {
    return seedProtected(email, superuser, type, AuthentikUser.STAFF_PATH);
  }

  public AuthentikUser seedProtected(String email, boolean superuser, String type, String path) {
    AuthentikUser user =
        new AuthentikUser(
            nextPk++,
            UUID.randomUUID().toString(),
            email,
            email,
            email,
            true,
            superuser,
            type,
            path);
    users.put(user.pk(), user);
    return user;
  }

  /** An ordinary authentik user (a tourist, another admin) in the given path. */
  public AuthentikUser seedInPath(String email, String path) {
    return seedProtected(email, false, "internal", path);
  }

  private AuthentikUser newUser(String email, String name) {
    AuthentikUser user =
        new AuthentikUser(
            nextPk++,
            UUID.randomUUID().toString(),
            email,
            name,
            email,
            true,
            false,
            "internal",
            AuthentikUser.STAFF_PATH);
    users.put(user.pk(), user);
    return user;
  }

  public Optional<AuthentikUser> user(String uuid) {
    return users.values().stream().filter(u -> u.uuid().equals(uuid)).findFirst();
  }

  public Set<String> groupsOf(int pk) {
    return groups.getOrDefault(pk, Set.of());
  }

  public int userCount() {
    return users.size();
  }

  /** The calls that changed something, e.g. "setActive 100 false". */
  public List<String> changes() {
    return List.copyOf(changes);
  }

  private void check(String call) {
    if (down) {
      throw new AuthentikException("authentik did not answer");
    }
    if (call.equals(failOnChange)) {
      failOnChange = null;
      throw new AuthentikException("authentik failed: " + call);
    }
  }

  @Override
  public Optional<AuthentikUser> findByEmailOrUsername(String email) {
    check("find");
    return users.values().stream()
        .filter(u -> email.equals(u.username()) || email.equals(u.email()))
        .map(AuthentikUser::requireTravelerStaff)
        .findFirst();
  }

  @Override
  public Optional<AuthentikUser> findByUuid(String uuid) {
    check("find");
    return user(uuid).map(AuthentikUser::requireTravelerStaff);
  }

  @Override
  public Optional<AuthentikUser> findTouristByUuid(String uuid) {
    check("find");
    return user(uuid)
        .map(u ->
            u.requireTourist(
                groupsOf(u.pk()),
                java.util.List.of(
                    "traveler-administrators", "traveler-partners", "traveler-partner-admins")));
  }

  @Override
  public void deleteUser(int pk) {
    check("deleteUser");
    if (users.remove(pk) != null) {
      groups.remove(pk);
      changes.add("deleteUser " + pk);
    }
  }

  @Override
  public AuthentikUser createUser(String email, String name) {
    check("createUser");
    if (users.values().stream().anyMatch(u -> email.equals(u.username()))) {
      throw new AuthentikConflictException("exists");
    }
    changes.add("createUser " + email);
    return newUser(email, name);
  }

  @Override
  public void setActive(int pk, boolean active) {
    check("setActive");
    AuthentikUser u = users.get(pk);
    users.put(
        pk,
        new AuthentikUser(
            pk,
            u.uuid(),
            u.username(),
            u.name(),
            u.email(),
            active,
            u.superuser(),
            u.type(),
            u.path()));
    changes.add("setActive " + pk + " " + active);
  }

  @Override
  public Map<String, String> namesOfStaff() {
    check("namesOfStaff");
    Map<String, String> names = new HashMap<>();
    users.values().forEach(u -> names.put(u.uuid(), u.name()));
    return names;
  }

  @Override
  public void addToGroup(int pk, String groupName) {
    check("addToGroup");
    groups.computeIfAbsent(pk, k -> new HashSet<>()).add(groupName);
    changes.add("addToGroup " + pk + " " + groupName);
  }

  @Override
  public void removeFromGroup(int pk, String groupName) {
    check("removeFromGroup");
    groups.computeIfAbsent(pk, k -> new HashSet<>()).remove(groupName);
    changes.add("removeFromGroup " + pk + " " + groupName);
  }

  @Override
  public String createRecoveryLink(int pk) {
    check("createRecoveryLink");
    changes.add("createRecoveryLink " + pk);
    return "https://auth.test/if/flow/recovery/?flow_token=t" + pk;
  }
}
