package ro.upb.traveler.admin.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.StaffUser;
import ro.upb.traveler.admin.statistics.StoreStatisticsResponse.RewardTotal;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository;

class StoreStatisticsServiceTest {

  // 22:30 UTC on 20 December is already 21 December in Bucharest.
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-20T22:30:00Z"), ZoneOffset.UTC);

  private final InMemoryRewardStore store = new InMemoryRewardStore();
  private final InMemoryStatisticsRepository rows = new InMemoryStatisticsRepository();
  private final StoreStatisticsService service =
      new StoreStatisticsService(store.partnerRepository, rows, CLOCK);

  private final UUID idA = UUID.randomUUID();
  private final UUID idB = UUID.randomUUID();
  private final StaffUser ownerA = new StaffUser(UUID.randomUUID(), "a@example.ro", "partner", idA);
  private final StaffUser ownerB =
      new StaffUser(UUID.randomUUID(), "b@example.ro", "partner_admin", idB);
  private Partner storeA;
  private Partner storeB;
  private final UUID coffee = UUID.randomUUID();
  private final UUID cake = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    storeA = store.addPartner(idA, "Cafe A");
    storeB = store.addPartner(idB, "Cafe B");
  }

  private static LocalDate day(String date) {
    return LocalDate.parse(date);
  }

  private static ErrorResponseException error(Throwable t) {
    return (ErrorResponseException) t;
  }

  @Test
  void theDefaultIsTheLast30DaysUpToTodayInBucharest() {
    StoreStatisticsResponse stats = service.myStatistics(null, null, ownerA);

    assertThat(stats.to()).isEqualTo(day("2026-12-21"));
    assertThat(stats.from()).isEqualTo(day("2026-11-22"));
    assertThat(stats.days()).hasSize(30);
    assertThat(stats.days().get(0).day()).isEqualTo(day("2026-11-22"));
    assertThat(stats.days().get(29).day()).isEqualTo(day("2026-12-21"));
  }

  @Test
  void aStoreSeesItsRewardsAndDaysInTheRange() {
    rows.add(coffee, "Coffee", storeA.id(), day("2026-12-10"), 3, 450);
    rows.add(coffee, "Coffee", storeA.id(), day("2026-12-11"), 2, 300);
    rows.add(cake, "Cake", storeA.id(), day("2026-12-11"), 1, 80);
    rows.add(cake, "Cake", storeA.id(), day("2026-12-01"), 9, 720);

    StoreStatisticsResponse stats =
        service.myStatistics(day("2026-12-09"), day("2026-12-12"), ownerA);

    assertThat(stats.from()).isEqualTo(day("2026-12-09"));
    assertThat(stats.to()).isEqualTo(day("2026-12-12"));
    assertThat(stats.rewards())
        .containsExactly(
            new RewardTotal(coffee, "Coffee", 5, 750), new RewardTotal(cake, "Cake", 1, 80));
    assertThat(stats.days())
        .extracting(StoreStatisticsResponse.Day::day, StoreStatisticsResponse.Day::redemptions)
        .containsExactly(
            org.assertj.core.api.Assertions.tuple(day("2026-12-09"), 0),
            org.assertj.core.api.Assertions.tuple(day("2026-12-10"), 3),
            org.assertj.core.api.Assertions.tuple(day("2026-12-11"), 3),
            org.assertj.core.api.Assertions.tuple(day("2026-12-12"), 0));
  }

  @Test
  void bothEndsOfTheRangeAreIncluded() {
    rows.add(coffee, "Coffee", storeA.id(), day("2026-12-09"), 1, 150);
    rows.add(coffee, "Coffee", storeA.id(), day("2026-12-12"), 1, 150);

    assertThat(service.myStatistics(day("2026-12-09"), day("2026-12-12"), ownerA).rewards())
        .containsExactly(new RewardTotal(coffee, "Coffee", 2, 300));
  }

  @Test
  void aStoreNeverSeesTheRowsOfAnotherStore() {
    rows.add(coffee, "Coffee", storeA.id(), day("2026-12-10"), 3, 450);
    rows.add(coffee, "Coffee", storeB.id(), day("2026-12-10"), 7, 1050);
    rows.add(cake, "Cake", storeB.id(), day("2026-12-10"), 4, 320);

    StoreStatisticsResponse mine =
        service.myStatistics(day("2026-12-01"), day("2026-12-20"), ownerA);
    StoreStatisticsResponse theirs =
        service.myStatistics(day("2026-12-01"), day("2026-12-20"), ownerB);

    assertThat(mine.rewards()).containsExactly(new RewardTotal(coffee, "Coffee", 3, 450));
    assertThat(mine.days()).extracting(StoreStatisticsResponse.Day::redemptions).containsOnly(0, 3);
    assertThat(mine.days().stream().mapToInt(StoreStatisticsResponse.Day::redemptions).sum())
        .isEqualTo(3);
    assertThat(theirs.rewards())
        .containsExactly(
            new RewardTotal(coffee, "Coffee", 7, 1050), new RewardTotal(cake, "Cake", 4, 320));
  }

  @Test
  void aStoreWithoutRowsHasEmptyRewardsAndZeroDays() {
    StoreStatisticsResponse stats =
        service.myStatistics(day("2026-12-01"), day("2026-12-03"), ownerA);

    assertThat(stats.rewards()).isEmpty();
    assertThat(stats.days()).hasSize(3).allMatch(d -> d.redemptions() == 0);
  }

  @Test
  void aSingleDayIsAValidRange() {
    assertThat(service.myStatistics(day("2026-12-05"), day("2026-12-05"), ownerA).days())
        .hasSize(1);
  }

  @Test
  void onlyFromGivesTheRangeUpToToday() {
    StoreStatisticsResponse stats = service.myStatistics(day("2026-12-15"), null, ownerA);

    assertThat(stats.to()).isEqualTo(day("2026-12-21"));
    assertThat(stats.days()).hasSize(7);
  }

  @Test
  void onlyToGivesThe30DaysBeforeIt() {
    StoreStatisticsResponse stats = service.myStatistics(null, day("2026-12-10"), ownerA);

    assertThat(stats.from()).isEqualTo(day("2026-11-11"));
    assertThat(stats.days()).hasSize(30);
  }

  @Test
  void aRangeOf366DaysIsAllowedAndOf367IsNot() {
    assertThat(service.myStatistics(day("2026-01-01"), day("2027-01-01"), ownerA).days())
        .hasSize(366);

    assertThatThrownBy(() -> service.myStatistics(day("2025-12-30"), day("2026-12-31"), ownerA))
        .satisfies(t -> assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void aStartAfterTheEndIsRefused() {
    assertThatThrownBy(() -> service.myStatistics(day("2026-12-10"), day("2026-12-09"), ownerA))
        .satisfies(t -> assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void anAccountWithoutAStoreIs404NoStore() {
    StaffUser nobody = new StaffUser(UUID.randomUUID(), "none@example.ro", "partner");

    assertThatThrownBy(() -> service.myStatistics(null, null, nobody))
        .satisfies(t -> {
          assertThat(error(t).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
          assertThat(error(t).getBody().getProperties()).containsEntry("code", "NO_STORE");
        });
  }
}
