package ro.upb.traveler.admin.authentik;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.AbstractConstruct;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/**
 * The authentik blueprints of the test environment, read as data: the three staff groups, the
 * second factor for administrators and partner admins (and not for plain partners), and the test
 * users. A change of the group names has to change the defaults of the admin backend too.
 */
class StaffBlueprintTest {

  private static final Path BLUEPRINTS = Path.of("..", "infra", "test", "authentik", "blueprints");
  private static final Path TEST_ENV = Path.of("..", "infra", "test");

  /** authentik's own tags (!KeyOf, !Find, !Env) are kept as text. */
  private static final class BlueprintConstructor extends SafeConstructor {
    BlueprintConstructor() {
      super(new LoaderOptions());
      this.yamlConstructors.put(
          null,
          new AbstractConstruct() {
            @Override
            public Object construct(Node node) {
              String tag = node.getTag().getValue();
              if (node instanceof ScalarNode scalar) {
                return tag + " " + scalar.getValue();
              }
              if (node instanceof SequenceNode sequence) {
                return tag + " " + constructSequence(sequence);
              }
              return tag;
            }
          });
    }
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> entries(String file) throws IOException {
    Object loaded =
        new Yaml(new BlueprintConstructor()).load(Files.readString(BLUEPRINTS.resolve(file)));
    return (List<Map<String, Object>>) ((Map<String, Object>) loaded).get("entries");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object value) {
    return (Map<String, Object>) value;
  }

  private static List<Map<String, Object>> ofModel(List<Map<String, Object>> all, String model) {
    return all.stream().filter(e -> model.equals(e.get("model"))).toList();
  }

  private static Map<String, Object> groupOf(List<Map<String, Object>> all, String name) {
    return ofModel(all, "authentik_core.group").stream()
        .filter(e -> name.equals(map(e.get("identifiers")).get("name")))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no group " + name));
  }

  @Test
  void thereAreExactlyTheThreeStaffGroupsAndTheirNamesAreTheDefaultsOfTheBackend()
      throws IOException {
    List<Map<String, Object>> all = entries("traveler-staff.yaml");
    AuthentikProperties defaults =
        new AuthentikProperties(null, null, null, null, null, null, null);

    Set<String> names =
        ofModel(all, "authentik_core.group").stream()
            .map(e -> (String) map(e.get("identifiers")).get("name"))
            .collect(Collectors.toSet());

    assertThat(names)
        .containsExactlyInAnyOrderElementsOf(defaults.staffGroupNames())
        .containsExactlyInAnyOrder(
            "traveler-administrators", "traveler-partners", "traveler-partner-admins");
  }

  @Test
  void theBackendMayViewTheGroupsAndChangeTheirMembersIncludingThePartnerAdminGroup()
      throws IOException {
    List<Map<String, Object>> all = entries("traveler-staff.yaml");

    for (String name :
        List.of("traveler-administrators", "traveler-partners", "traveler-partner-admins")) {
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> permissions =
          (List<Map<String, Object>>) groupOf(all, name).get("permissions");
      assertThat(permissions)
          .as(name)
          .extracting(p -> p.get("permission"))
          .containsExactlyInAnyOrder(
              "authentik_core.view_group",
              "authentik_core.add_user_to_group",
              "authentik_core.remove_user_from_group");
      assertThat(permissions)
          .allSatisfy(p -> assertThat(p.get("role")).isEqualTo("!KeyOf backend-role"));
    }
  }

  @Test
  void theSecondFactorStageOfTheAdminSignInAppliesToAdministratorsAndPartnerAdminsOnly()
      throws IOException {
    List<Map<String, Object>> all = entries("traveler-staff.yaml");

    List<Map<String, Object>> bindings =
        ofModel(all, "authentik_policies.policybinding").stream()
            .filter(
                e -> "!KeyOf mfa-validate-binding".equals(map(e.get("identifiers")).get("target")))
            .toList();

    assertThat(bindings)
        .extracting(e -> map(e.get("identifiers")).get("group"))
        .containsExactly("!KeyOf administrators-group", "!KeyOf partner-admins-group");
    // Every binding is enabled and, without a match, lets the person through (no stage).
    assertThat(bindings)
        .allSatisfy(e -> {
          Map<String, Object> attrs = map(e.get("attrs"));
          assertThat(attrs.get("enabled")).isEqualTo(true);
          assertThat(attrs.get("negate")).isEqualTo(false);
          assertThat(attrs.get("failure_result")).isEqualTo(false);
        });
    // One matching group is enough: the bindings are alternatives.
    Map<String, Object> binding =
        ofModel(all, "authentik_flows.flowstagebinding").stream()
            .filter(e -> "mfa-validate-binding".equals(e.get("id")))
            .findFirst()
            .orElseThrow();
    assertThat(map(binding.get("attrs")).get("policy_engine_mode")).isEqualTo("any");
    // Plain partners are not bound to any second-factor stage.
    assertThat(all.stream().map(Object::toString))
        .noneMatch(text -> text.contains("group=!KeyOf partners-group"));
  }

  @Test
  void theLoginStageForPeopleWithoutADeviceCoversPartnerAdminsToo() throws IOException {
    List<Map<String, Object>> all = entries("traveler-staff.yaml");

    Map<String, Object> policy =
        ofModel(all, "authentik_policies_expression.expressionpolicy").stream()
            .filter(e -> "admin-without-device-policy".equals(e.get("id")))
            .findFirst()
            .orElseThrow();
    String expression = (String) map(policy.get("attrs")).get("expression");

    assertThat(expression)
        .contains("name=\"traveler-administrators\"")
        .contains("name=\"traveler-partner-admins\"")
        .contains("not ak_user_has_authenticator(request.user)")
        .doesNotContain("traveler-partners");
    // The enrolment stage lets the person enrol a device when none exists yet.
    Map<String, Object> stage =
        ofModel(all, "authentik_stages_authenticator_validate.authenticatorvalidatestage").stream()
            .filter(e -> "mfa-login-stage".equals(e.get("id")))
            .findFirst()
            .orElseThrow();
    assertThat(map(stage.get("attrs")).get("not_configured_action")).isEqualTo("configure");
  }

  @Test
  void theTestPartnerAdminIsInTheGroupWithItsOwnPasswordVariable() throws IOException {
    List<Map<String, Object>> all = entries("test-users.yaml");

    Map<String, Object> user =
        ofModel(all, "authentik_core.user").stream()
            .filter(e ->
                "traveler-test-partner-admin".equals(map(e.get("identifiers")).get("username")))
            .findFirst()
            .orElseThrow();
    Map<String, Object> attrs = map(user.get("attrs"));

    assertThat(attrs.get("groups").toString()).contains("traveler-partner-admins");
    assertThat(attrs.get("path")).isEqualTo("users/traveler-staff");
    assertThat(attrs.get("password")).isEqualTo("!Env TEST_PARTNER_ADMIN_PASSWORD");
    assertThat(attrs.get("is_active")).isEqualTo(true);
    // The partner stays a plain partner.
    List<String> partnerGroups =
        ofModel(all, "authentik_core.user").stream()
            .filter(e -> "traveler-test-partner".equals(map(e.get("identifiers")).get("username")))
            .map(e -> map(e.get("attrs")).get("groups").toString())
            .toList();
    assertThat(partnerGroups)
        .singleElement()
        .asString()
        .contains("traveler-partners")
        .doesNotContain("admins");
  }

  @Test
  void theNewPasswordVariableIsPassedToTheWorkerAndDocumentedInTheExample() throws IOException {
    String compose = Files.readString(TEST_ENV.resolve("compose.yaml"));
    String example = Files.readString(TEST_ENV.resolve(".env.example"));

    assertThat(compose).contains("TEST_PARTNER_ADMIN_PASSWORD: ${TEST_PARTNER_ADMIN_PASSWORD:?");
    assertThat(example.lines().toList()).contains("TEST_PARTNER_ADMIN_PASSWORD=change-me");
  }

  @Test
  void theSeedScriptSeedsThePartnerAdminAsPartnerAdminOfTheSameStore() throws IOException {
    List<String> lines = Files.readAllLines(TEST_ENV.resolve("seed-staff.sh"));
    List<String> seeds =
        new ArrayList<>(
            lines.stream().filter(l -> l.trim().startsWith("seed traveler-test-")).toList());

    assertThat(seeds.stream().map(String::trim))
        .contains(
            "seed traveler-test-partner partner store",
            "seed traveler-test-partner-admin partner_admin store");
  }
}
