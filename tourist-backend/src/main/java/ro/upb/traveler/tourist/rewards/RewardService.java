package ro.upb.traveler.tourist.rewards;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** The marketplace: the rewards that can be redeemed now, with the tourist's balance. */
@Service
class RewardService {

  private final RewardCatalogService catalog;
  private final RedemptionStore balances;
  private final Clock clock;

  RewardService(RewardCatalogService catalog, RedemptionStore balances, Clock clock) {
    this.catalog = catalog;
    this.balances = balances;
    this.clock = clock;
  }

  /**
   * Active rewards inside their availability window that have a store; cheapest first. {@code
   * affordable} and {@code missingPoints} come from the balance read from the database (the source
   * of truth, never cached).
   */
  RewardsDto list(UUID userId) {
    Instant now = clock.instant();
    int balance = balances.balance(userId);
    List<RewardDto> rewards =
        catalog.get().rewards().stream()
            .filter(r -> r.isAvailableAt(now))
            .sorted(Comparator.comparingInt(Reward::pointCost).thenComparing(Reward::title))
            .map(r -> RewardDto.of(r, balance))
            .toList();
    return new RewardsDto(balance, rewards);
  }
}
