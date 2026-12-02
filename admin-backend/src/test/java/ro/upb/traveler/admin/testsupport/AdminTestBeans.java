package ro.upb.traveler.admin.testsupport;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.authentik.AuthentikProperties;
import ro.upb.traveler.admin.features.FeatureFlagService;
import ro.upb.traveler.admin.partner.PartnerRepository;
import ro.upb.traveler.admin.qr.QrCodeService;
import ro.upb.traveler.admin.reward.RewardRepository;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;

/** Fakes for the web slice tests: no database and no object storage. */
@TestConfiguration
public class AdminTestBeans {

  /** QR signing keys made for the tests; the public key verifies the printed tokens. */
  public static final KeyPair QR_KEYS = ed25519();

  @Bean
  public InMemoryAttractionRepository attractionRepository() {
    return new InMemoryAttractionRepository();
  }

  @Bean
  public InMemoryInboxRepository inboxRepository() {
    return new InMemoryInboxRepository();
  }

  @Bean
  public InMemoryStatisticsRepository statisticsRepository() {
    return new InMemoryStatisticsRepository();
  }

  @Bean
  public InMemoryRewardStore rewardStore() {
    return new InMemoryRewardStore();
  }

  @Bean
  public PartnerRepository partnerRepository(InMemoryRewardStore store) {
    return store.partnerRepository;
  }

  @Bean
  public RewardRepository rewardRepository(InMemoryRewardStore store) {
    return store.rewardRepository;
  }

  /** 20 December 2026, 12:00 UTC: 14:00 on the same day in Bucharest. */
  @Bean
  public Clock statisticsClock() {
    return Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC);
  }

  /** The client of the tourist backend's voucher scan; each test says what it answers. */
  @Bean
  public VouchersApi touristVouchersApi() {
    return Mockito.mock(VouchersApi.class);
  }

  @Bean
  public InMemoryFeatureFlags featureFlagTable() {
    return new InMemoryFeatureFlags();
  }

  @Bean
  public FeatureFlagService featureFlagService(InMemoryFeatureFlags table) {
    // No caching: a test sees a change at once.
    return new FeatureFlagService(table, Clock.systemUTC(), Duration.ZERO);
  }

  @Bean
  public InMemoryAuditLog auditLog() {
    return new InMemoryAuditLog();
  }

  @Bean
  public FakePhotoStorage photoStorage() {
    return new FakePhotoStorage();
  }

  @Bean
  public InMemoryStaffRepository staffRepository() {
    return new InMemoryStaffRepository();
  }

  @Bean
  public InMemoryStaffAccountRepository staffAccountRepository() {
    return new InMemoryStaffAccountRepository();
  }

  @Bean
  public FakeAuthentikClient authentikClient() {
    return new FakeAuthentikClient();
  }

  @Bean
  public AuthentikProperties authentikProperties() {
    return new AuthentikProperties(null, null, null, null, null, null, null);
  }

  /** The tourist backend's account operations; tests set what the mock answers. */
  @Bean
  public AppUsersApi appUsersApi() {
    return Mockito.mock(AppUsersApi.class);
  }

  @Bean
  public TransactionOperations transactionOperations() {
    return TransactionOperations.withoutTransaction();
  }

  @Bean
  public QrCodeService qrCodeService() {
    return new QrCodeService(QR_KEYS.getPrivate());
  }

  private static KeyPair ed25519() {
    try {
      return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A validated access token of authentik with this subject. */
  public static JwtRequestPostProcessor token(String subject) {
    return jwt().jwt(j -> j.issuer(InMemoryStaffRepository.ISSUER).subject(subject));
  }

  public static JwtRequestPostProcessor cityAdmin() {
    return token("city-admin-subject");
  }

  public static JwtRequestPostProcessor travelerAdmin() {
    return token("traveler-admin-subject");
  }

  public static JwtRequestPostProcessor partner() {
    return token("partner-subject");
  }

  /** A partner admin of the same store as {@link #partner()}. */
  public static JwtRequestPostProcessor partnerAdmin() {
    return token("partner-admin-subject");
  }

  /** A partner admin of the other store. */
  public static JwtRequestPostProcessor partnerAdminB() {
    return token("partner-admin-b-subject");
  }

  /** The second partner account, of another store. */
  public static JwtRequestPostProcessor partnerB() {
    return token("partner-b-subject");
  }
}
