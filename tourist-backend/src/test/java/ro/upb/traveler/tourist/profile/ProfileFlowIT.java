package ro.upb.traveler.tourist.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.auth.TestTokens;
import ro.upb.traveler.tourist.sms.LogSmsVerificationClient;

/**
 * Phone verification and profile setup through HTTP, with PostgreSQL and Redis and the real log
 * provider. The tests read the code from the WARN line the provider writes, like a tester reading
 * the log of the test stack.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProfileFlowIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final Pattern LOGGED_CODE = Pattern.compile("SMS code for \\S+: (\\d{6}) ");
  private static final AtomicLong PHONE_SEQUENCE =
      new AtomicLong(10_000_000L + (System.nanoTime() % 80_000_000L));

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  private static final ListAppender<ILoggingEvent> LOG = new ListAppender<>();

  @BeforeAll
  static void captureTheSmsLog() {
    LOG.start();
    ((Logger) LoggerFactory.getLogger(LogSmsVerificationClient.class)).addAppender(LOG);
  }

  @AfterAll
  static void releaseTheSmsLog() {
    ((Logger) LoggerFactory.getLogger(LogSmsVerificationClient.class)).detachAppender(LOG);
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;

  // helpers

  private static String newPhone() {
    return "+407" + PHONE_SEQUENCE.incrementAndGet();
  }

  /** The code of the last SMS the log provider "sent". */
  private static String lastCode() {
    List<ILoggingEvent> events = List.copyOf(LOG.list);
    Matcher m = LOGGED_CODE.matcher(events.get(events.size() - 1).getFormattedMessage());
    assertThat(m.find()).as("the log has an SMS code line").isTrue();
    return m.group(1);
  }

  private static String wrong(String code) {
    return code.equals("000000") ? "000001" : "000000";
  }

  private static String bearer(String subject) {
    return "Bearer " + TOKENS.token(subject);
  }

  private static String newSubject() {
    return "user-" + UUID.randomUUID();
  }

  private String startSession(String subject) throws Exception {
    return mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private String userId(String subject) throws Exception {
    return JsonPath.read(startSession(subject), "$.userId");
  }

  private ResultActions sendCode(String subject, String phone) throws Exception {
    return mvc.perform(
        post("/me/phone/send-code")
            .header(HttpHeaders.AUTHORIZATION, bearer(subject))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"phone\": \"" + phone + "\"}"));
  }

  private ResultActions putProfile(
      String subject, String phone, String code, boolean age, String language) throws Exception {
    return mvc.perform(
        put("/me/profile")
            .header(HttpHeaders.AUTHORIZATION, bearer(subject))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"firstName\": \"Ana\", \"lastName\": \"Pop\", \"phone\": \""
                    + phone
                    + "\", \"code\": \""
                    + code
                    + "\", \"ageConfirmed\": "
                    + age
                    + (language == null ? "" : ", \"language\": \"" + language + "\"")
                    + "}"));
  }

  private int profileRows(String userId) {
    return jdbc.queryForObject(
        "select count(*) from user_profiles where user_id = ?::uuid", Integer.class, userId);
  }

  /** Signs up, verifies the phone and saves the profile. */
  private String completeProfile(String subject, String phone) throws Exception {
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    putProfile(subject, phone, lastCode(), true, null).andExpect(status().isOk());
    return id;
  }

  // tests

  @Test
  void sessionThenCodeThenProfileMakesTheAccountActive() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    String id = userId(subject);

    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("PROFILE_NOT_FOUND"));

    // 1. The code request: 202, no body, and the code is not in the answer.
    sendCode(subject, phone).andExpect(status().isAccepted()).andExpect(content().string(""));
    String code = lastCode();
    // Only a hash is in Redis, for at most 10 minutes.
    assertThat(redis.opsForHash().entries("otp:" + phone).values())
        .noneMatch(value -> value.toString().equals(code));
    assertThat(redis.getExpire("otp:" + phone, TimeUnit.SECONDS)).isBetween(1L, 600L);
    // The account status is cached as profile_pending.
    assertThat(redis.opsForValue().get("user-status:" + id)).isEqualTo("profile_pending");

    // 2. The profile: the account becomes active.
    putProfile(subject, phone, code, true, "en")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.userId").value(id))
        .andExpect(jsonPath("$.firstName").value("Ana"))
        .andExpect(jsonPath("$.lastName").value("Pop"))
        .andExpect(jsonPath("$.phone").value(phone))
        .andExpect(jsonPath("$.language").value("en"))
        .andExpect(jsonPath("$.pointsBalance").value(0))
        .andExpect(jsonPath("$.status").value("active"));

    assertThat(
            jdbc.queryForMap(
                "select p.phone_e164, p.language, u.status, p.phone_verified_at is not null as v,"
                    + " p.age_confirmed_at is not null as a"
                    + " from user_profiles p join app_users u on u.id = p.user_id"
                    + " where p.user_id = ?::uuid",
                id))
        .containsEntry("phone_e164", phone)
        .containsEntry("language", "en")
        .containsEntry("status", "active")
        .containsEntry("v", true)
        .containsEntry("a", true);
    // The code is used up, and the cached status was evicted after the commit.
    assertThat(redis.hasKey("otp:" + phone)).isFalse();
    assertThat(redis.hasKey("user-status:" + id)).isFalse();

    // 3. The session sees the complete profile, and the profile can be read.
    mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"))
        .andExpect(jsonPath("$.profileComplete").value(true));
    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"))
        .andExpect(jsonPath("$.phone").value(phone));
    assertThat(redis.opsForValue().get("user-status:" + id)).isEqualTo("active");
  }

  @Test
  void aRomanianNationalNumberIsNormalisedForTheCodeAndTheProfile() throws Exception {
    String subject = newSubject();
    String national = "07" + String.format("%08d", PHONE_SEQUENCE.incrementAndGet() % 100_000_000L);
    String e164 = "+40" + national.substring(1);
    userId(subject);

    sendCode(subject, national).andExpect(status().isAccepted());
    putProfile(subject, e164, lastCode(), true, null)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.phone").value(e164))
        .andExpect(jsonPath("$.language").value("ro"));
  }

  @Test
  void aWrongCodeIs400AndTheRightCodeStillWorksAfterwards() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    String code = lastCode();

    putProfile(subject, phone, wrong(code), true, null)
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("CODE_INVALID"));
    assertThat(profileRows(id)).isZero();

    putProfile(subject, phone, code, true, null).andExpect(status().isOk());
    assertThat(profileRows(id)).isEqualTo(1);
  }

  @Test
  void fiveWrongCodesBurnTheCode() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    String code = lastCode();

    for (int i = 0; i < 4; i++) {
      putProfile(subject, phone, wrong(code), true, null)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("CODE_INVALID"));
    }
    putProfile(subject, phone, wrong(code), true, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));

    putProfile(subject, phone, code, true, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("CODE_EXPIRED"));
    assertThat(profileRows(id)).isZero();
  }

  @Test
  void anExpiredCodeIs400WithTheExpiredCode() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    String code = lastCode();

    // Shorten the 10 minutes instead of waiting for them.
    assertThat(redis.expire("otp:" + phone, java.time.Duration.ofMillis(300))).isTrue();
    org.awaitility.Awaitility.await().until(() -> !redis.hasKey("otp:" + phone));

    putProfile(subject, phone, code, true, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("CODE_EXPIRED"));
    assertThat(profileRows(id)).isZero();
  }

  @Test
  void aCodeForAnotherNumberIsNotAccepted() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());

    putProfile(subject, newPhone(), lastCode(), true, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("CODE_EXPIRED"));
  }

  @Test
  void aPhoneOfAnotherUserIs409ForTheCodeAndForTheProfile() throws Exception {
    String phone = newPhone();
    completeProfile(newSubject(), phone);

    String other = newSubject();
    String otherId = userId(other);
    sendCode(other, phone)
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("PHONE_ALREADY_USED"));
    // No code was sent, so a guessed code cannot work either.
    putProfile(other, phone, "123456", true, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PHONE_ALREADY_USED"));
    assertThat(profileRows(otherId)).isZero();
  }

  @Test
  void theUniquePhoneRuleHoldsEvenIfTheCheckIsBypassed() throws Exception {
    // Simulates the race: the number is taken between the check and the write.
    String phone = newPhone();
    String subject = newSubject();
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    String code = lastCode();
    jdbc.update("insert into app_users (oidc_issuer, oidc_subject) values ('x', ?)", "racer-" + id);
    jdbc.update(
        """
        insert into user_profiles (user_id, first_name, last_name, phone_e164,
                                   phone_verified_at, age_confirmed_at)
        select id, 'Dan', 'Ene', ?, now(), now() from app_users where oidc_subject = ?
        """,
        phone,
        "racer-" + id);

    putProfile(subject, phone, code, true, null)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PHONE_ALREADY_USED"));
    assertThat(profileRows(id)).isZero();
    assertThat(
            jdbc.queryForObject(
                "select status from app_users where id = ?::uuid", String.class, id))
        .isEqualTo("profile_pending");
  }

  @Test
  void theSixthCodeForANumberWithinAnHourIs429() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    userId(subject);

    for (int i = 0; i < 5; i++) {
      sendCode(subject, phone).andExpect(status().isAccepted());
    }
    String retryAfter =
        sendCode(subject, phone)
            .andExpect(status().isTooManyRequests())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andReturn()
            .getResponse()
            .getHeader(HttpHeaders.RETRY_AFTER);
    assertThat(Long.parseLong(retryAfter)).isBetween(1L, 3600L);

    // The limit belongs to the number: another account asking for it is limited too.
    String other = newSubject();
    userId(other);
    sendCode(other, phone).andExpect(status().isTooManyRequests());
  }

  @Test
  void theNumberLimitStartsAgainWhenTheWindowEnds() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    userId(subject);
    for (int i = 0; i < 5; i++) {
      sendCode(subject, phone).andExpect(status().isAccepted());
    }
    sendCode(subject, phone).andExpect(status().isTooManyRequests());

    redis.delete("rl:otp-phone:" + phone);

    sendCode(subject, phone).andExpect(status().isAccepted());
  }

  @Test
  void theEleventhCodeOfOneAccountWithinAnHourIs429EvenForNewNumbers() throws Exception {
    String subject = newSubject();
    userId(subject);

    for (int i = 0; i < 10; i++) {
      sendCode(subject, newPhone()).andExpect(status().isAccepted());
    }
    sendCode(subject, newPhone())
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
  }

  @Test
  void withoutAgeConfirmationTheAnswerIs400AndNoProfileIsCreated() throws Exception {
    String subject = newSubject();
    String phone = newPhone();
    String id = userId(subject);
    sendCode(subject, phone).andExpect(status().isAccepted());
    String code = lastCode();

    putProfile(subject, phone, code, false, null)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("ageConfirmed"))
        .andExpect(jsonPath("$.errors[0].code").value("AGE_NOT_CONFIRMED"));

    assertThat(profileRows(id)).isZero();
    assertThat(
            jdbc.queryForObject(
                "select status from app_users where id = ?::uuid", String.class, id))
        .isEqualTo("profile_pending");
    // The code was not used up: after confirming the age the same code works.
    putProfile(subject, phone, code, true, null).andExpect(status().isOk());
  }

  @Test
  void aProfileCanBeChangedWithANewPhoneAndANewCode() throws Exception {
    String subject = newSubject();
    String id = completeProfile(subject, newPhone());
    jdbc.update("update user_profiles set points_balance = 40 where user_id = ?::uuid", id);
    String newPhone = newPhone();

    sendCode(subject, newPhone).andExpect(status().isAccepted());
    putProfile(subject, newPhone, lastCode(), true, "en")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.phone").value(newPhone))
        .andExpect(jsonPath("$.language").value("en"))
        .andExpect(jsonPath("$.pointsBalance").value(40))
        .andExpect(jsonPath("$.status").value("active"));
    assertThat(profileRows(id)).isEqualTo(1);
  }

  @Test
  void anAccountThatNeverStartedASessionIsRefused() throws Exception {
    sendCode(newSubject(), newPhone()).andExpect(status().isForbidden());
  }

  @Test
  void aDeactivatedAccountIsRefused() throws Exception {
    String subject = newSubject();
    String id = userId(subject);
    jdbc.update("update app_users set status = 'deactivated' where id = ?::uuid", id);
    redis.delete("user-status:" + id);

    sendCode(subject, newPhone()).andExpect(status().isForbidden());
    mvc.perform(get("/me/profile").header(HttpHeaders.AUTHORIZATION, bearer(subject)))
        .andExpect(status().isForbidden());
  }
}
