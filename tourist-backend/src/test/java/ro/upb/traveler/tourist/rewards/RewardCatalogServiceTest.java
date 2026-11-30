package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.InternalReward.StatusEnum;

class RewardCatalogServiceTest {

  private final InternalApi admin = mock(InternalApi.class);
  private final RewardCache cache = mock(RewardCache.class);
  private final RewardCatalogService service =
      new RewardCatalogService(admin, cache, Duration.ZERO);

  private final RewardCatalog last =
      new RewardCatalog(
          7,
          List.of(
              RewardFixtures.reward(
                  UUID.randomUUID(),
                  "Old",
                  10,
                  RewardFixtures.store(RewardFixtures.CENTRAL, "Central"))));

  @Test
  void aFreshCopyIsServedWithoutAskingTheAdminBackend() {
    RewardCatalog fresh = new RewardCatalog(3, List.of());
    when(cache.fresh()).thenReturn(Optional.of(fresh));

    assertThat(service.get()).isSameAs(fresh);

    verifyNoInteractions(admin);
  }

  @Test
  void aMissFetchesEverythingAndCachesIt() {
    UUID id = UUID.randomUUID();
    when(cache.fresh()).thenReturn(Optional.empty());
    when(admin.getRewards(null))
        .thenReturn(
            RewardFixtures.changes(
                9,
                RewardFixtures.adminReward(
                    id,
                    StatusEnum.ACTIVE,
                    "Coffee",
                    150,
                    RewardFixtures.adminStore(RewardFixtures.CENTRAL, "Central"))));

    RewardCatalog catalog = service.get();

    assertThat(catalog.version()).isEqualTo(9);
    assertThat(catalog.rewards()).extracting(Reward::id).containsExactly(id);
    verify(cache).put(catalog);
  }

  @Test
  void whenTheAdminBackendIsDownTheLastCopyIsServed() {
    when(cache.fresh()).thenReturn(Optional.empty());
    when(cache.last()).thenReturn(Optional.of(last));
    when(admin.getRewards(null)).thenThrow(new ResourceAccessException("connection refused"));

    assertThat(service.get()).isSameAs(last);

    verify(cache, never()).put(any());
  }

  @Test
  void withNothingCachedAndTheAdminBackendDownTheRequestFails() {
    when(cache.fresh()).thenReturn(Optional.empty());
    when(cache.last()).thenReturn(Optional.empty());
    when(admin.getRewards(null)).thenThrow(new ResourceAccessException("connection refused"));

    assertThatThrownBy(service::get).isInstanceOf(RewardsUnavailableException.class);
  }

  @Test
  void afterAFailureTheAdminBackendIsNotAskedAgainDuringTheBackoff() {
    RewardCatalogService backingOff = new RewardCatalogService(admin, cache, Duration.ofMinutes(1));
    when(cache.fresh()).thenReturn(Optional.empty());
    when(cache.last()).thenReturn(Optional.of(last));
    when(admin.getRewards(null)).thenThrow(new ResourceAccessException("connection refused"));

    backingOff.get();
    backingOff.get();
    backingOff.get();

    verify(admin, times(1)).getRewards(null);
  }

  @Test
  void aSuccessfulFetchClearsTheBackoff() {
    when(cache.fresh()).thenReturn(Optional.empty());
    when(admin.getRewards(null)).thenReturn(RewardFixtures.changes(1));

    service.get();
    service.get();

    verify(admin, times(2)).getRewards(null);
  }
}
