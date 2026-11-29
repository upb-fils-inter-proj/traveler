package ro.upb.traveler.tourist.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import ro.upb.traveler.tourist.auth.AuthService;

class AccountServiceTest {

  private final AccountRepository accounts = mock(AccountRepository.class);
  private final AuthService auth = mock(AuthService.class);
  private final AccountService service =
      new AccountService(
          accounts, auth, new AccountProperties(Duration.ofDays(7), Duration.ofDays(7)));
  private final UUID id = UUID.randomUUID();

  private AccountSummary summary(String status) {
    return new AccountSummary(id, status, Instant.now(), null, "Ana", "Popescu", "+40 7** *** 123");
  }

  @Test
  void deactivationIsWrittenFirstAndTheCachedStatusIsDroppedAfterIt() {
    when(accounts.find(id))
        .thenReturn(Optional.of(summary("active")), Optional.of(summary("deactivated")));

    Optional<AccountSummary> result = service.deactivate(id);

    assertThat(result).get().extracting(AccountSummary::status).isEqualTo("deactivated");
    InOrder order = inOrder(accounts, auth);
    order.verify(accounts).deactivate(id);
    order.verify(auth).evictStatus(id);
  }

  @Test
  void deactivatingAnUnknownAccountChangesNothing() {
    when(accounts.find(id)).thenReturn(Optional.empty());

    assertThat(service.deactivate(id)).isEmpty();
    assertThat(service.reactivate(id)).isEmpty();

    verify(accounts, never()).deactivate(any());
    verify(accounts, never()).reactivate(any());
    verify(auth, never()).evictStatus(any());
  }

  @Test
  void deactivatingTwiceAnswersTheSameWay() {
    when(accounts.find(id)).thenReturn(Optional.of(summary("deactivated")));

    assertThat(service.deactivate(id))
        .get()
        .extracting(AccountSummary::status)
        .isEqualTo("deactivated");
    assertThat(service.deactivate(id))
        .get()
        .extracting(AccountSummary::status)
        .isEqualTo("deactivated");
  }

  @Test
  void reactivationDropsTheCachedStatusToo() {
    when(accounts.find(id)).thenReturn(Optional.of(summary("active")));

    service.reactivate(id);

    InOrder order = inOrder(accounts, auth);
    order.verify(accounts).reactivate(id);
    order.verify(auth).evictStatus(id);
  }

  @Test
  void aDeletionRequestDeactivatesAtOnceAndIsScheduledAfterTheGracePeriod() {
    Instant requested = Instant.parse("2026-12-10T10:00:00Z");
    when(accounts.requestDeletion(id)).thenReturn(Optional.of(requested));

    Instant scheduledFor = service.requestDeletion(id);

    assertThat(scheduledFor).isEqualTo(Instant.parse("2026-12-17T10:00:00Z"));
    verify(auth).evictStatus(id);
  }

  @Test
  void aSecondDeletionRequestKeepsTheFirstTime() {
    // The repository returns the time of the first request again.
    Instant first = Instant.parse("2026-12-10T10:00:00Z");
    when(accounts.requestDeletion(id)).thenReturn(Optional.of(first));

    assertThat(service.requestDeletion(id)).isEqualTo(service.requestDeletion(id));
  }

  @Test
  void theGracePeriodMustBeLessThanThirtyDays() {
    assertThatThrownBy(() -> new AccountProperties(Duration.ofDays(30), Duration.ofDays(7)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AccountProperties(Duration.ofDays(-1), Duration.ofDays(7)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new AccountProperties(Duration.ofDays(29), Duration.ofDays(7)).deletionGracePeriod())
        .isEqualTo(Duration.ofDays(29));
  }

  @Test
  void theDefaultsAreSevenDays() {
    AccountProperties defaults =
        new Binder(new MapConfigurationPropertySource(Map.of()))
            .bindOrCreate("traveler.account", AccountProperties.class);

    assertThat(defaults.deletionGracePeriod()).isEqualTo(Duration.ofDays(7));
    assertThat(defaults.exportRetention()).isEqualTo(Duration.ofDays(7));
  }

  @Test
  void theGracePeriodCanBeSetInTheConfiguration() {
    AccountProperties configured =
        new Binder(
                new MapConfigurationPropertySource(
                    Map.of("traveler.account.deletion-grace-period", "3d")))
            .bindOrCreate("traveler.account", AccountProperties.class);

    assertThat(configured.deletionGracePeriod()).isEqualTo(Duration.ofDays(3));
  }
}
