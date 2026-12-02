package ro.upb.traveler.admin.staff;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.authentik.AuthentikProperties;
import ro.upb.traveler.admin.testsupport.FakeAuthentikClient;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryStaffAccountRepository;

/** The service must get its settings in any context, also one without SecurityConfig. */
class StaffAccountServiceWiringTest {

  @Test
  void theServiceIsCreatedWithoutSecurityConfig() {
    new ApplicationContextRunner()
        .withPropertyValues("traveler.security.issuer=https://auth.test/application/o/x/")
        .withBean(InMemoryStaffAccountRepository.class)
        .withBean(
            ro.upb.traveler.admin.partner.PartnerRepository.class,
            () -> new ro.upb.traveler.admin.testsupport.InMemoryRewardStore().partnerRepository)
        .withBean(InMemoryAuditLog.class)
        .withBean(FakeAuthentikClient.class)
        .withBean(
            AuthentikProperties.class,
            () -> new AuthentikProperties(null, null, null, null, null, null, null))
        .withBean(TransactionOperations.class, TransactionOperations::withoutTransaction)
        .withUserConfiguration(Service.class)
        .run(
            context -> assertThat(context).hasNotFailed().hasSingleBean(StaffAccountService.class));
  }

  @Import(StaffAccountService.class)
  static class Service {}
}
