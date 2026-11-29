package ro.upb.traveler.admin.reward;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Rewards and their assignments to partner stores. */
public interface RewardRepository {

  /** The next value of the global reward version sequence. Call it inside the transaction. */
  long nextVersion();

  Optional<Reward> findById(UUID id);

  /** Locks the row until the transaction ends. */
  Optional<Reward> findByIdForUpdate(UUID id);

  List<Reward> findAll(boolean includeDeactivated);

  void insert(Reward reward, UUID createdBy);

  /** Writes the content, the status and the version; updated_at becomes now. */
  void update(Reward reward);

  /** The assignments of each reward, with the store data, sorted by store name. */
  Map<UUID, List<Assignment>> assignmentsOf(Collection<UUID> rewardIds);

  Optional<Assignment> findAssignment(UUID rewardId, UUID partnerId);

  /** Makes the assignment active: inserts it or reactivates a removed one (clears the removal). */
  void assign(UUID rewardId, UUID partnerId);

  /** Marks the assignment removed, with removed_at = now. */
  void markRemoved(UUID rewardId, UUID partnerId, String reason, UUID removedBy);

  /** Assignments that are currently removed, newest first; both filters are optional. */
  List<Removal> findRemovals(UUID partnerId, UUID rewardId);

  /** The rewards of one store with the assignment, active or removed. */
  List<StoreReward> findForPartner(UUID partnerId);

  /** Gives every reward with an active assignment at the store this version. */
  void bumpForPartner(UUID partnerId, long version);

  ChangedRewards findChangedSince(long since);

  /** A reward as one store sees it. */
  record StoreReward(Reward reward, Assignment assignment) {}
}
