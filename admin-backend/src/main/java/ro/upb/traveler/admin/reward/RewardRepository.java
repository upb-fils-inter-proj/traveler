package ro.upb.traveler.admin.reward;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Rewards and the row that says whether each is offered at its store (reward_assignments: one
 * active row at most per reward).
 */
public interface RewardRepository {

  /** The next value of the global reward version sequence. Call it inside the transaction. */
  long nextVersion();

  Optional<Reward> findById(UUID id);

  /** Locks the row until the transaction ends. */
  Optional<Reward> findByIdForUpdate(UUID id);

  /** Every reward with its row at its own store, sorted by title. */
  List<StoreReward> findAll(boolean includeDeactivated);

  /** Inserts the reward and its active row at its own store ({@code reward.partnerId()}). */
  void insert(Reward reward, UUID createdBy);

  /** Writes the content, the status and the version; updated_at becomes now. */
  void update(Reward reward);

  Optional<Assignment> findAssignment(UUID rewardId, UUID partnerId);

  /** Marks the assignment removed, with removed_at = now (the reward leaves the store). */
  void markRemoved(UUID rewardId, UUID partnerId, String reason, UUID removedBy);

  /** Assignments that are currently removed, newest first; both filters are optional. */
  List<Removal> findRemovals(UUID partnerId, UUID rewardId);

  /** The rewards of one store (the ones it owns) with the assignment, active or removed. */
  List<StoreReward> findForPartner(UUID partnerId);

  /** Gives every reward with an active assignment at the store this version. */
  void bumpForPartner(UUID partnerId, long version);

  ChangedRewards findChangedSince(long since);

  /** A reward with its row at its own store. */
  record StoreReward(Reward reward, Assignment assignment) {}
}
