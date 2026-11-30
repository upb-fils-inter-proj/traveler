package ro.upb.traveler.tourist.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.AccountStatus;

/** ProfileRepository against PostgreSQL 16 with the real migrations. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class ProfileRepositoryIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Autowired private ProfileRepository profiles;
  @Autowired private JdbcTemplate jdbc;

  private UUID newUser() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into app_users (id, oidc_issuer, oidc_subject) values (?, 'iss', ?)",
        id,
        id.toString());
    return id;
  }

  private static String phone() {
    return "+407"
        + String.format(
            "%08d", Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000);
  }

  @Test
  void upsertInsertsAProfileWithVerifiedTimestampsAndDefaultLanguage() {
    UUID id = newUser();
    String phone = phone();

    profiles.upsert(id, "Ana", "Pop", phone, null);

    UserProfile profile = profiles.findByUserId(id).orElseThrow();
    assertThat(profile.firstName()).isEqualTo("Ana");
    assertThat(profile.lastName()).isEqualTo("Pop");
    assertThat(profile.phoneE164()).isEqualTo(phone);
    assertThat(profile.language()).isEqualTo("ro");
    assertThat(profile.pointsBalance()).isZero();
    assertThat(profile.status()).isEqualTo(AccountStatus.PROFILE_PENDING);
    assertThat(profile.phoneVerifiedAt()).isNotNull();
    assertThat(profile.ageConfirmedAt()).isNotNull();
  }

  @Test
  void upsertUpdatesAnExistingProfileAndKeepsPointsAndLanguageWhenOmitted() {
    UUID id = newUser();
    profiles.upsert(id, "Ana", "Pop", phone(), "en");
    jdbc.update("update user_profiles set points_balance = 120 where user_id = ?", id);
    String newPhone = phone();

    profiles.upsert(id, "Ioana", "Popa", newPhone, null);

    UserProfile profile = profiles.findByUserId(id).orElseThrow();
    assertThat(profile.firstName()).isEqualTo("Ioana");
    assertThat(profile.phoneE164()).isEqualTo(newPhone);
    assertThat(profile.language()).isEqualTo("en");
    assertThat(profile.pointsBalance()).isEqualTo(120);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from user_profiles where user_id = ?", Integer.class, id))
        .isEqualTo(1);
  }

  @Test
  void aPhoneOfAnotherProfileIsADuplicateKey() {
    String phone = phone();
    profiles.upsert(newUser(), "Ana", "Pop", phone, null);

    assertThatThrownBy(() -> profiles.upsert(newUser(), "Dan", "Ene", phone, null))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  void findUserIdByPhoneFindsTheOwner() {
    UUID id = newUser();
    String phone = phone();
    profiles.upsert(id, "Ana", "Pop", phone, null);

    assertThat(profiles.findUserIdByPhone(phone)).contains(id);
    assertThat(profiles.findUserIdByPhone(phone())).isEmpty();
  }

  @Test
  void activateOnlyMovesProfilePendingToActive() {
    UUID pending = newUser();
    UUID deactivated = newUser();
    jdbc.update("update app_users set status = 'deactivated' where id = ?", deactivated);

    assertThat(profiles.activate(pending)).isTrue();
    assertThat(profiles.activate(pending)).isFalse();
    assertThat(profiles.activate(deactivated)).isFalse();

    assertThat(
            jdbc.queryForObject(
                "select status from app_users where id = ?", String.class, deactivated))
        .isEqualTo("deactivated");
  }

  @Test
  void findByUserIdIsEmptyWithoutProfile() {
    assertThat(profiles.findByUserId(newUser())).isEmpty();
  }
}
