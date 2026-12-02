package ro.upb.traveler.admin.authentik;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** What the client sends to authentik: exact paths, methods, headers and bodies. */
class HttpAuthentikClientTest {

  private static final String API = "http://authentik.test/api/v3";
  private static final String TOKEN = "secret-api-token";
  private static final String UUID1 = "6f1c2b1e-0000-4000-8000-000000000001";
  private static final String USER =
      """
      {"pk": 101, "uuid": "6f1c2b1e-0000-4000-8000-000000000001", "username": "ana@example.ro",
       "name": "Ana Popescu", "email": "ana@example.ro", "is_active": true, "is_superuser": false, "type": "internal", "path": "users/traveler-staff", "avatar": "x"}
      """;
  private static final String GROUPS =
      "{\"pagination\": {\"next\": 0}, \"results\": [{\"pk\": \"g-1\", \"name\": \"traveler-partners\"}]}";

  private MockRestServiceServer server;
  private HttpAuthentikClient client;

  @BeforeEach
  void setUp() {
    client =
        clientWith(
            new AuthentikProperties(
                API + "/", TOKEN, null, null, null, "https://auth.example.ro", "days=1"));
  }

  private HttpAuthentikClient clientWith(AuthentikProperties properties) {
    RestClient.Builder builder = AuthentikConfig.restClientBuilder(properties);
    server = MockRestServiceServer.bindTo(builder).build();
    return new HttpAuthentikClient(builder.build(), properties);
  }

  private static String page(String... users) {
    return "{\"pagination\": {\"next\": 0}, \"results\": [" + String.join(",", users) + "]}";
  }

  @Test
  void thePingAsksForOneUserWithTheServiceToken() {
    server
        .expect(requestTo(API + "/core/users/?page_size=1&include_groups=false"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer " + TOKEN))
        .andRespond(withSuccess(page(), MediaType.APPLICATION_JSON));

    client.ping();

    server.verify();
  }

  @Test
  void aPingAnsweredWithAnErrorFails() {
    server
        .expect(requestTo(API + "/core/users/?page_size=1&include_groups=false"))
        .andRespond(withServerError());

    assertThatThrownBy(() -> client.ping()).isInstanceOf(AuthentikException.class);
  }

  @Test
  void findsAUserByUsernameThenByEmail() {
    server
        .expect(
            requestTo(
                API
                    + "/core/users/?username=ana%2Bx%40example.ro&include_groups=false&page_size=5"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer " + TOKEN))
        .andRespond(withSuccess(page(), MediaType.APPLICATION_JSON));
    server
        .expect(
            requestTo(
                API + "/core/users/?email=ana%2Bx%40example.ro&include_groups=false&page_size=5"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(page(USER), MediaType.APPLICATION_JSON));

    AuthentikUser user = client.findByEmailOrUsername("ana+x@example.ro").orElseThrow();

    assertThat(user)
        .isEqualTo(
            new AuthentikUser(
                101,
                UUID1,
                "ana@example.ro",
                "Ana Popescu",
                "ana@example.ro",
                true,
                false,
                "internal",
                "users/traveler-staff"));
    server.verify();
  }

  private static String user(int pk, String username, boolean superuser, String type, String path) {
    return "{\"pk\": "
        + pk
        + ", \"uuid\": \"u-"
        + pk
        + "\", \"username\": \""
        + username
        + "\", \"name\": \"n\", \"email\": \""
        + username
        + "\", \"is_active\": true,"
        + " \"is_superuser\": "
        + superuser
        + ", \"type\": \""
        + type
        + "\", \"path\": \""
        + path
        + "\"}";
  }

  private void expectLookup(String filter, String value, String... users) {
    server
        .expect(
            requestTo(
                API + "/core/users/?" + filter + "=" + value + "&include_groups=false&page_size=5"))
        .andRespond(withSuccess(page(users), MediaType.APPLICATION_JSON));
  }

  private static void assertRefused(Runnable lookup, String code) {
    assertThatThrownBy(lookup::run)
        .isInstanceOfSatisfying(
            NotStaffAccountException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
              assertThat(e.getBody().getProperties()).containsEntry("code", code);
            });
  }

  @Test
  void aSuperuserOrServiceAccountIsRefusedEvenInTheStaffPath() {
    expectLookup("uuid", "u-1", user(1, "akadmin", true, "internal", "users/traveler-staff"));
    expectLookup("uuid", "u-2", user(2, "bot", false, "service_account", "users/traveler-staff"));
    expectLookup("uuid", "u-3", user(3, "bot3", false, "internal_service_account", "users"));
    expectLookup("uuid", "u-4", user(4, "akadmin", true, "internal", "users"));

    assertRefused(() -> client.findByUuid("u-1"), "PROTECTED_ACCOUNT");
    assertRefused(() -> client.findByUuid("u-2"), "PROTECTED_ACCOUNT");
    assertRefused(() -> client.findByUuid("u-3"), "PROTECTED_ACCOUNT");
    assertRefused(() -> client.findByUuid("u-4"), "PROTECTED_ACCOUNT");
    server.verify();
  }

  @Test
  void aUserOutsideTheStaffPathIsRefused() {
    for (String path :
        new String[] {
          "users", "", "users/traveler-staff/sub", "users/traveler-staff2", "Users/Traveler-Staff"
        }) {
      server.reset();
      expectLookup("uuid", "u-5", user(5, "tourist@example.ro", false, "internal", path));
      assertRefused(() -> client.findByUuid("u-5"), "NOT_A_STAFF_ACCOUNT");
      server.verify();
    }
  }

  @Test
  void aUserWithoutAPathIsRefused() {
    expectLookup(
        "uuid",
        "u-6",
        "{\"pk\": 6, \"uuid\": \"u-6\", \"username\": \"x\", \"is_active\": true,"
            + " \"is_superuser\": false, \"type\": \"internal\"}");

    assertRefused(() -> client.findByUuid("u-6"), "NOT_A_STAFF_ACCOUNT");
  }

  @Test
  void theLookupByEmailRefusesWhenAnyMatchIsNotStaff() {
    expectLookup("username", "a%40x.ro");
    expectLookup(
        "email",
        "a%40x.ro",
        user(7, "a@x.ro", false, "internal", "users/traveler-staff"),
        user(8, "other", false, "internal", "users"));

    assertRefused(() -> client.findByEmailOrUsername("a@x.ro"), "NOT_A_STAFF_ACCOUNT");
    server.verify();
  }

  @Test
  void theSuperuserFlagAndTheTypeProtectTheUser() {
    assertThat(
            new AuthentikUser(1, "u", "a", "a", "a", true, true, "internal", "users").isProtected())
        .isTrue();
    assertThat(
            new AuthentikUser(
                    3, "u", "a", "a", "a", true, false, "internal", "users/traveler-staff")
                .isProtected())
        .isFalse();
    assertThat(
            new AuthentikUser(4, "u", "a", "a", "a", true, false, "service_account", "users")
                .isProtected())
        .isTrue();
    assertThat(
            new AuthentikUser(5, "u", "a", "a", "a", true, false, "internal_service_account", "x")
                .isProtected())
        .isTrue();
  }

  @Test
  void findsAUserByUuid() {
    server
        .expect(requestTo(API + "/core/users/?uuid=" + UUID1 + "&include_groups=false&page_size=5"))
        .andRespond(withSuccess(page(), MediaType.APPLICATION_JSON));

    assertThat(client.findByUuid(UUID1)).isEmpty();
    server.verify();
  }

  private static String tourist(String path, boolean superuser, String type, String groups) {
    return """
    {"pk": 205, "uuid": "6f1c2b1e-0000-4000-8000-000000000001", "username": "t@example.ro",
     "name": "Tina", "email": "t@example.ro", "is_active": true, "is_superuser": %s,
     "type": "%s", "path": "%s", "groups_obj": %s}
    """
        .formatted(superuser, type, path, groups);
  }

  private void expectTouristLookup(String user) {
    server.reset();
    server
        .expect(requestTo(API + "/core/users/?uuid=" + UUID1 + "&include_groups=true&page_size=2"))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header("Authorization", "Bearer " + TOKEN))
        .andRespond(withSuccess(page(user), MediaType.APPLICATION_JSON));
  }

  @Test
  void findsATouristByUuidWithItsGroups() {
    expectTouristLookup(tourist("users", false, "internal", "[{\"name\": \"other\"}]"));

    assertThat(client.findTouristByUuid(UUID1)).get().extracting(AuthentikUser::pk).isEqualTo(205);
    server.verify();
  }

  @Test
  void noUserWithThatUuidIsEmpty() {
    server
        .expect(requestTo(API + "/core/users/?uuid=" + UUID1 + "&include_groups=true&page_size=2"))
        .andRespond(withSuccess(page(), MediaType.APPLICATION_JSON));

    assertThat(client.findTouristByUuid(UUID1)).isEmpty();
  }

  @Test
  void staffAndProtectedUsersAreNotTourists() {
    expectTouristLookup(tourist("users/traveler-staff", false, "internal", "[]"));
    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);

    expectTouristLookup(tourist("users", false, "internal", "[{\"name\": \"traveler-partners\"}]"));
    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);

    expectTouristLookup(
        tourist("users", false, "internal", "[{\"name\": \"traveler-partner-admins\"}]"));
    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);

    expectTouristLookup(tourist("users", true, "internal", "[]"));
    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);

    expectTouristLookup(tourist("goauthentik.io/service-accounts", false, "service_account", "[]"));
    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);
  }

  @Test
  void theConfiguredStaffGroupNamesAreUsed() {
    HttpAuthentikClient custom =
        clientWith(
            new AuthentikProperties(
                API, TOKEN, "my-admins", "my-partners", "my-partner-admins", null, null));
    server
        .expect(requestTo(API + "/core/users/?uuid=" + UUID1 + "&include_groups=true&page_size=2"))
        .andRespond(
            withSuccess(
                page(tourist("users", false, "internal", "[{\"name\": \"my-admins\"}]")),
                MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> custom.findTouristByUuid(UUID1))
        .isInstanceOf(NotATouristException.class);
  }

  @Test
  void anAnswerWithoutGroupsIsNotTrusted() {
    expectTouristLookup(USER.replace("users/traveler-staff", "users"));

    assertThatThrownBy(() -> client.findTouristByUuid(UUID1))
        .isInstanceOf(AuthentikException.class)
        .isNotInstanceOf(NotATouristException.class);
  }

  @Test
  void deletesTheUserWithADeleteByPk() {
    server
        .expect(requestTo(API + "/core/users/205/"))
        .andExpect(method(HttpMethod.DELETE))
        .andExpect(header("Authorization", "Bearer " + TOKEN))
        .andRespond(withNoContent());

    client.deleteUser(205);
    server.verify();
  }

  @Test
  void aUserThatIsAlreadyGoneIsNotAnErrorButOtherFailuresAre() {
    server.expect(requestTo(API + "/core/users/205/")).andRespond(withStatus(HttpStatus.NOT_FOUND));
    client.deleteUser(205);

    server.reset();
    server.expect(requestTo(API + "/core/users/205/")).andRespond(withServerError());
    assertThatThrownBy(() -> client.deleteUser(205)).isInstanceOf(AuthentikException.class);

    server.reset();
    server.expect(requestTo(API + "/core/users/205/")).andRespond(withStatus(HttpStatus.FORBIDDEN));
    assertThatThrownBy(() -> client.deleteUser(205)).isInstanceOf(AuthentikException.class);
  }

  @Test
  void createsTheUserInThePathOfTheStaff() {
    server
        .expect(requestTo(API + "/core/users/"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer " + TOKEN))
        .andExpect(header("Content-Type", "application/json"))
        .andExpect(
            content()
                .json(
                    """
                    {"username": "ana@example.ro", "name": "Ana Popescu", "email": "ana@example.ro",
                     "is_active": true, "path": "users/traveler-staff"}
                    """,
                    true))
        .andRespond(
            withStatus(HttpStatus.CREATED).body(USER).contentType(MediaType.APPLICATION_JSON));

    assertThat(client.createUser("ana@example.ro", "Ana Popescu").pk()).isEqualTo(101);
    server.verify();
  }

  @Test
  void aRejectedUserIsAConflict() {
    server
        .expect(requestTo(API + "/core/users/"))
        .andRespond(
            withStatus(HttpStatus.BAD_REQUEST)
                .body("{\"username\": [\"This field must be unique.\"]}")
                .contentType(MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.createUser("ana@example.ro", "Ana"))
        .isInstanceOf(AuthentikConflictException.class);
  }

  @Test
  void setsIsActiveWithAPatch() {
    server
        .expect(requestTo(API + "/core/users/101/"))
        .andExpect(method(HttpMethod.PATCH))
        .andExpect(content().json("{\"is_active\": false}", true))
        .andRespond(withSuccess(USER, MediaType.APPLICATION_JSON));

    client.setActive(101, false);
    server.verify();
  }

  @Test
  void looksTheGroupUpByNameAndAddsAndRemovesTheUser() {
    server
        .expect(requestTo(API + "/core/groups/?name=traveler-partners&include_users=false"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(GROUPS, MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(API + "/core/groups/g-1/add_user/"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json("{\"pk\": 101}", true))
        .andRespond(withNoContent());
    server
        .expect(requestTo(API + "/core/groups/?name=traveler-partners&include_users=false"))
        .andRespond(withSuccess(GROUPS, MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(API + "/core/groups/g-1/remove_user/"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json("{\"pk\": 101}", true))
        .andRespond(withNoContent());

    client.addToGroup(101, "traveler-partners");
    client.removeFromGroup(101, "traveler-partners");
    server.verify();
  }

  @Test
  void aMissingGroupIsAnError() {
    server
        .expect(requestTo(API + "/core/groups/?name=traveler-partners&include_users=false"))
        .andRespond(withSuccess(page(), MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> client.addToGroup(101, "traveler-partners"))
        .isInstanceOf(AuthentikException.class)
        .hasMessageContaining("traveler-partners");
  }

  @Test
  void theRecoveryLinkMovesToThePublicAddress() {
    server
        .expect(requestTo(API + "/core/users/101/recovery/"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json("{\"token_duration\": \"days=1\"}", true))
        .andRespond(
            withSuccess(
                "{\"link\": \"http://authentik-server:9000/if/flow/recovery/?flow_token=abc%3D\"}",
                MediaType.APPLICATION_JSON));

    assertThat(client.createRecoveryLink(101))
        .isEqualTo("https://auth.example.ro/if/flow/recovery/?flow_token=abc%3D");
    server.verify();
  }

  @Test
  void aRelativeRecoveryLinkGetsThePublicAddress() {
    assertThat(client.publicLink("/if/flow/recovery/?flow_token=t"))
        .isEqualTo("https://auth.example.ro/if/flow/recovery/?flow_token=t");
  }

  @Test
  void withoutAPublicUrlAndDurationTheLinkAndTheRequestStayAsTheyAre() {
    HttpAuthentikClient plain =
        clientWith(new AuthentikProperties(API, TOKEN, null, null, null, "", ""));
    server
        .expect(requestTo(API + "/core/users/101/recovery/"))
        .andExpect(content().bytes(new byte[0]))
        .andRespond(
            withSuccess(
                "{\"link\": \"http://authentik-server:9000/x?t=1\"}", MediaType.APPLICATION_JSON));

    assertThat(plain.createRecoveryLink(101)).isEqualTo("http://authentik-server:9000/x?t=1");
  }

  @Test
  void collectsTheNamesOfTheThreeStaffGroupsPageByPage() {
    String second =
        "{\"pk\": 102, \"uuid\": \"u-2\", \"name\": \"Bob\", \"username\": \"b\", \"email\": \"b\", \"is_active\": true}";
    String base =
        API
            + "/core/users/?groups_by_name=traveler-administrators&groups_by_name=traveler-partners"
            + "&groups_by_name=traveler-partner-admins&include_groups=false&page_size=100&page=";
    server
        .expect(requestTo(base + "1"))
        .andRespond(
            withSuccess(
                "{\"pagination\": {\"next\": 2}, \"results\": [" + USER + "]}",
                MediaType.APPLICATION_JSON));
    server
        .expect(requestTo(base + "2"))
        .andRespond(withSuccess(page(second), MediaType.APPLICATION_JSON));

    assertThat(client.namesOfStaff()).isEqualTo(Map.of(UUID1, "Ana Popescu", "u-2", "Bob"));
    server.verify();
  }

  @Test
  void aServerErrorIsAnAuthentikException() {
    server.expect(requestTo(API + "/core/users/101/")).andRespond(withServerError());

    assertThatThrownBy(() -> client.setActive(101, true))
        .isInstanceOf(AuthentikException.class)
        .isNotInstanceOf(AuthentikConflictException.class);
  }

  @Test
  void aRefusedTokenIsAnAuthentikExceptionWithoutTheToken() {
    server.expect(requestTo(API + "/core/users/101/")).andRespond(withStatus(HttpStatus.FORBIDDEN));

    assertThatThrownBy(() -> client.setActive(101, true))
        .isInstanceOf(AuthentikException.class)
        .hasMessageNotContaining(TOKEN);
  }

  @Test
  void aConnectionFailureIsAnAuthentikException() {
    server
        .expect(requestTo(API + "/core/users/101/"))
        .andRespond(request -> {
          throw new IOException("connection refused");
        });

    assertThatThrownBy(() -> client.setActive(101, true)).isInstanceOf(AuthentikException.class);
  }

  @Test
  void withoutConfigurationNothingIsSent() {
    HttpAuthentikClient unconfigured =
        clientWith(new AuthentikProperties("", "", null, null, null, null, null));

    assertThatThrownBy(() -> unconfigured.findByUuid("x")).isInstanceOf(AuthentikException.class);
    server.verify();
  }
}
