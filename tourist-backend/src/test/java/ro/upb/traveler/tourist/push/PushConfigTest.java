package ro.upb.traveler.tourist.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The provider is chosen by configuration, and an unknown one stops the startup. */
class PushConfigTest {

  @Configuration
  @Import(PushConfig.class)
  static class Setup {
    @Bean
    Clock clock() {
      return Clock.systemUTC();
    }
  }

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Setup.class);

  @Test
  void logIsTheProviderOfTheTestEnvironment() {
    runner
        .withPropertyValues("traveler.push.provider=log")
        .run(context ->
            assertThat(context.getBean(PushSender.class)).isInstanceOf(LogPushSender.class));
  }

  @Test
  void theProviderNameIsNotCaseOrSpaceSensitive() {
    runner
        .withPropertyValues("traveler.push.provider= LOG ")
        .run(context ->
            assertThat(context.getBean(PushSender.class)).isInstanceOf(LogPushSender.class));
  }

  @Test
  void anUnknownProviderStopsTheStartup() {
    runner
        .withPropertyValues("traveler.push.provider=apns-direct")
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .hasMessageContaining("traveler.push.provider must be one of [log, fcm]")
                .hasMessageContaining("apns-direct"));
  }

  @Test
  void aBlankProviderStopsTheStartup() {
    runner
        .withPropertyValues("traveler.push.provider=")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void fcmWithoutCredentialsStopsTheStartup() {
    runner
        .withPropertyValues("traveler.push.provider=fcm")
        .run(context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .hasMessageContaining("TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON"));
  }

  @Test
  void fcmWithAServiceAccountIsSelected() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    String pem =
        "-----BEGIN PRIVATE KEY-----\n"
            + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
            + "\n-----END PRIVATE KEY-----\n";
    String json =
        new ObjectMapper()
            .createObjectNode()
            .put("project_id", "p")
            .put("client_email", "a@p.iam.gserviceaccount.com")
            .put("private_key", pem)
            .toString();

    runner
        .withPropertyValues(
            "traveler.push.provider=fcm", "traveler.push.fcm.service-account-json=" + json)
        .run(context ->
            assertThat(context.getBean(PushSender.class)).isInstanceOf(FcmPushSender.class));
  }
}
