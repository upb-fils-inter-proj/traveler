package ro.upb.traveler.admin.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.authentik.AuthentikUser;
import ro.upb.traveler.admin.authentik.NotATouristException;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;

class TouristIdentityServiceTest {

  private final FakeAuthentikClient authentik = new FakeAuthentikClient();
  private final TouristIdentityService service = new TouristIdentityService(authentik);

  @BeforeEach
  void reset() {
    authentik.reset();
  }

  @Test
  void aTouristIsDeleted() {
    AuthentikUser tourist = authentik.seedInPath("tourist@example.ro", "users");

    assertThat(service.delete(tourist.uuid())).isTrue();

    assertThat(authentik.user(tourist.uuid())).isEmpty();
    assertThat(authentik.changes()).containsExactly("deleteUser " + tourist.pk());
  }

  @Test
  void aUserThatIsAlreadyGoneCountsAsDone() {
    assertThat(service.delete(UUID.randomUUID().toString())).isFalse();

    AuthentikUser tourist = authentik.seedInPath("tourist@example.ro", "users");
    assertThat(service.delete(tourist.uuid())).isTrue();
    assertThat(service.delete(tourist.uuid())).isFalse();
  }

  @Test
  void aSuperuserIsNeverDeleted() {
    AuthentikUser root = authentik.seedProtected("akadmin", true, "internal", "users");

    assertThatThrownBy(() -> service.delete(root.uuid())).isInstanceOf(NotATouristException.class);
    assertThat(authentik.user(root.uuid())).isPresent();
  }

  @Test
  void aServiceAccountIsNeverDeleted() {
    AuthentikUser account =
        authentik.seedProtected(
            "traveler-admin-backend-api",
            false,
            "service_account",
            "goauthentik.io/service-accounts");

    assertThatThrownBy(() -> service.delete(account.uuid()))
        .isInstanceOf(NotATouristException.class);
    assertThat(authentik.user(account.uuid())).isPresent();
  }

  @Test
  void aUserInTheStaffPathIsNeverDeleted() {
    AuthentikUser staff = authentik.seedInPath("staff@example.ro", AuthentikUser.STAFF_PATH);

    assertThatThrownBy(() -> service.delete(staff.uuid())).isInstanceOf(NotATouristException.class);
    assertThat(authentik.user(staff.uuid())).isPresent();
  }

  @Test
  void aMemberOfAStaffGroupIsNeverDeletedWhateverItsPath() {
    AuthentikUser admin = authentik.seedInPath("admin@example.ro", "users");
    authentik.addToGroup(admin.pk(), "traveler-administrators");
    AuthentikUser partner = authentik.seedInPath("partner@example.ro", "users");
    authentik.addToGroup(partner.pk(), "traveler-partners");
    AuthentikUser partnerAdmin = authentik.seedInPath("partner-admin@example.ro", "users");
    authentik.addToGroup(partnerAdmin.pk(), "traveler-partner-admins");

    assertThatThrownBy(() -> service.delete(admin.uuid())).isInstanceOf(NotATouristException.class);
    assertThatThrownBy(() -> service.delete(partner.uuid()))
        .isInstanceOf(NotATouristException.class);
    assertThatThrownBy(() -> service.delete(partnerAdmin.uuid()))
        .isInstanceOf(NotATouristException.class);
    assertThat(authentik.userCount()).isEqualTo(3);
  }

  @Test
  void aTouristInAnotherGroupIsDeleted() {
    AuthentikUser tourist = authentik.seedInPath("tourist@example.ro", "users");
    authentik.addToGroup(tourist.pk(), "some-other-group");

    assertThat(service.delete(tourist.uuid())).isTrue();
  }

  @Test
  void aSubjectThatIsNotAUuidIsRefused() {
    assertThatThrownBy(() -> service.delete("not-a-uuid"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(authentik.changes()).isEmpty();
  }

  @Test
  void whenAuthentikIsDownNothingIsDeletedAndTheCallFails() {
    AuthentikUser tourist = authentik.seedInPath("tourist@example.ro", "users");
    authentik.setDown(true);

    assertThatThrownBy(() -> service.delete(tourist.uuid())).isInstanceOf(AuthentikException.class);

    authentik.setDown(false);
    assertThat(authentik.user(tourist.uuid())).isPresent();
  }
}
