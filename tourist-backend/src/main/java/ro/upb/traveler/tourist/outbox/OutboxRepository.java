package ro.upb.traveler.tourist.outbox;

import java.util.Collection;
import java.util.List;

public interface OutboxRepository {

  /**
   * The oldest unsent events, at most {@code limit}, in the order they were written. The rows are
   * locked until the transaction ends; rows locked by another transaction are skipped.
   */
  List<OutboxEvent> lockUnsent(int limit);

  /** Marks the events (by row id) as sent now. */
  void markSent(Collection<Long> ids);
}
