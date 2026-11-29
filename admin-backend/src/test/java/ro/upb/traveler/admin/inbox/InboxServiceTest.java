package ro.upb.traveler.admin.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import ro.upb.traveler.admin.testsupport.InMemoryInboxRepository;

class InboxServiceTest {

  private final InMemoryInboxRepository repository = new InMemoryInboxRepository();
  private final InboxService service =
      new InboxService(repository, TransactionOperations.withoutTransaction());
  private final UUID attraction = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    repository.knowAttraction(attraction);
  }

  private InboxEvent claim(UUID eventId, Instant at) {
    return new InboxEvent(
        eventId, "claim", at, Map.of("attractionId", attraction.toString(), "points", 10));
  }

  @Test
  void aNewClaimIsRecordedAndCountedOnTheBucharestDay() {
    // 22:30 UTC on 29 November is already 30 November in Bucharest (UTC+2).
    InboxEvent event = claim(UUID.randomUUID(), Instant.parse("2026-11-29T22:30:00Z"));

    BatchResult result = service.process(List.of(event));

    assertThat(result).isEqualTo(new BatchResult(1, 0));
    assertThat(repository.eventIds()).containsExactly(event.eventId());
    assertThat(repository.claims(attraction, LocalDate.parse("2026-11-30"))).isEqualTo(1);
    assertThat(repository.claims(attraction, LocalDate.parse("2026-11-29"))).isZero();
  }

  @Test
  void aBatchSentTwiceIsCountedOnce() {
    List<InboxEvent> batch =
        List.of(
            claim(UUID.randomUUID(), Instant.parse("2026-11-29T10:00:00Z")),
            claim(UUID.randomUUID(), Instant.parse("2026-11-29T11:00:00Z")));

    BatchResult first = service.process(batch);
    BatchResult second = service.process(batch);

    assertThat(first).isEqualTo(new BatchResult(2, 0));
    assertThat(second).isEqualTo(new BatchResult(0, 2));
    assertThat(repository.claims(attraction, LocalDate.parse("2026-11-29"))).isEqualTo(2);
  }

  @Test
  void anIdRepeatedInsideOneBatchIsADuplicate() {
    UUID id = UUID.randomUUID();
    Instant at = Instant.parse("2026-11-29T10:00:00Z");

    BatchResult result = service.process(List.of(claim(id, at), claim(id, at)));

    assertThat(result).isEqualTo(new BatchResult(1, 1));
    assertThat(repository.claims(attraction, LocalDate.parse("2026-11-29"))).isEqualTo(1);
  }

  @Test
  void aClaimForAnUnknownAttractionIsRecordedButNotCounted() {
    UUID other = UUID.randomUUID();
    InboxEvent event =
        new InboxEvent(
            UUID.randomUUID(),
            "claim",
            Instant.parse("2026-11-29T10:00:00Z"),
            Map.of("attractionId", other.toString(), "points", 5));

    BatchResult result = service.process(List.of(event));

    assertThat(result).isEqualTo(new BatchResult(1, 0));
    assertThat(repository.claims(other, LocalDate.parse("2026-11-29"))).isZero();
  }

  private final UUID reward = UUID.randomUUID();
  private final UUID store = UUID.randomUUID();
  private static final LocalDate DAY = LocalDate.parse("2026-11-29");
  private static final Instant AT = Instant.parse("2026-11-29T10:00:00Z");

  private InboxEvent route(String type, UUID eventId, Object attractionIds) {
    return new InboxEvent(
        eventId, type, AT, Map.of("attractionIds", attractionIds, "durationMinutes", 120));
  }

  private InboxEvent redemption(UUID eventId, Instant at, UUID rewardId, UUID partnerId, int pts) {
    return new InboxEvent(
        eventId,
        "redemption",
        at,
        Map.of("rewardId", rewardId.toString(), "partnerId", partnerId.toString(), "points", pts));
  }

  @Test
  void aGeneratedRouteAddsOneInclusionToEachAttractionOnTheBucharestDay() {
    UUID second = UUID.randomUUID();
    repository.knowAttraction(second);
    InboxEvent event =
        new InboxEvent(
            UUID.randomUUID(),
            "route_generated",
            Instant.parse("2026-11-29T22:30:00Z"),
            Map.of("attractionIds", List.of(attraction.toString(), second.toString())));

    assertThat(service.process(List.of(event))).isEqualTo(new BatchResult(1, 0));

    LocalDate day = LocalDate.parse("2026-11-30");
    assertThat(repository.routeInclusions(attraction, day)).isEqualTo(1);
    assertThat(repository.routeInclusions(second, day)).isEqualTo(1);
    assertThat(repository.routeInclusions(attraction, DAY)).isZero();
    assertThat(repository.routesGenerated(day)).isEqualTo(1);
    assertThat(repository.routesCompleted(day)).isZero();
  }

  @Test
  void anAttractionRepeatedInOneRouteIsCountedOnce() {
    service.process(
        List.of(
            route(
                "route_generated",
                UUID.randomUUID(),
                List.of(attraction.toString(), attraction.toString()))));

    assertThat(repository.routeInclusions(attraction, DAY)).isEqualTo(1);
  }

  @Test
  void aGeneratedRouteWithUnknownOrBadIdsCountsTheRouteAndSkipsThoseIds() {
    UUID unknown = UUID.randomUUID();
    InboxEvent event =
        route(
            "route_generated",
            UUID.randomUUID(),
            List.of(attraction.toString(), unknown.toString(), "not-a-uuid"));

    assertThat(service.process(List.of(event))).isEqualTo(new BatchResult(1, 0));

    assertThat(repository.routeInclusions(attraction, DAY)).isEqualTo(1);
    assertThat(repository.routeInclusions(unknown, DAY)).isZero();
    assertThat(repository.routesGenerated(DAY)).isEqualTo(1);
  }

  @Test
  void aGeneratedRouteWithoutAttractionIdsIsRecordedAndCountedAsARoute() {
    InboxEvent event =
        new InboxEvent(UUID.randomUUID(), "route_generated", AT, Map.of("durationMinutes", 60));

    assertThat(service.process(List.of(event))).isEqualTo(new BatchResult(1, 0));

    assertThat(repository.routesGenerated(DAY)).isEqualTo(1);
  }

  @Test
  void aCompletedRouteIsCountedAsCompletedOnly() {
    service.process(
        List.of(route("route_completed", UUID.randomUUID(), List.of(attraction.toString()))));

    assertThat(repository.routesCompleted(DAY)).isEqualTo(1);
    assertThat(repository.routesGenerated(DAY)).isZero();
    assertThat(repository.routeInclusions(attraction, DAY)).isZero();
  }

  @Test
  void aRouteEventSentTwiceIsCountedOnce() {
    List<InboxEvent> batch =
        List.of(
            route("route_generated", UUID.randomUUID(), List.of(attraction.toString())),
            route("route_completed", UUID.randomUUID(), List.of(attraction.toString())));

    service.process(batch);
    assertThat(service.process(batch)).isEqualTo(new BatchResult(0, 2));

    assertThat(repository.routeInclusions(attraction, DAY)).isEqualTo(1);
    assertThat(repository.routesGenerated(DAY)).isEqualTo(1);
    assertThat(repository.routesCompleted(DAY)).isEqualTo(1);
  }

  @Test
  void aRedemptionAddsOneAndThePointsForTheRewardAndStoreOnTheBucharestDay() {
    repository.knowReward(reward);
    repository.knowPartner(store);
    service.process(
        List.of(
            redemption(
                UUID.randomUUID(), Instant.parse("2026-11-29T22:30:00Z"), reward, store, 150),
            redemption(
                UUID.randomUUID(), Instant.parse("2026-11-30T09:00:00Z"), reward, store, 150),
            redemption(
                UUID.randomUUID(), Instant.parse("2026-11-29T08:00:00Z"), reward, store, 40)));

    LocalDate next = LocalDate.parse("2026-11-30");
    assertThat(repository.redemptions(reward, store, next))
        .isEqualTo(new InMemoryInboxRepository.Redemptions(2, 300));
    assertThat(repository.redemptions(reward, store, DAY))
        .isEqualTo(new InMemoryInboxRepository.Redemptions(1, 40));
  }

  @Test
  void aRedemptionSentTwiceIsCountedOnce() {
    repository.knowReward(reward);
    repository.knowPartner(store);
    List<InboxEvent> batch = List.of(redemption(UUID.randomUUID(), AT, reward, store, 150));

    service.process(batch);
    assertThat(service.process(batch)).isEqualTo(new BatchResult(0, 1));

    assertThat(repository.redemptions(reward, store, DAY))
        .isEqualTo(new InMemoryInboxRepository.Redemptions(1, 150));
  }

  @Test
  void aRedemptionForAnUnknownRewardOrStoreIsRecordedButNotCounted() {
    repository.knowReward(reward);
    repository.knowPartner(store);
    InboxEvent unknownReward = redemption(UUID.randomUUID(), AT, UUID.randomUUID(), store, 5);
    InboxEvent unknownStore = redemption(UUID.randomUUID(), AT, reward, UUID.randomUUID(), 5);
    InboxEvent good = redemption(UUID.randomUUID(), AT, reward, store, 7);

    assertThat(service.process(List.of(unknownReward, unknownStore, good)))
        .isEqualTo(new BatchResult(3, 0));

    assertThat(repository.eventIds()).hasSize(3);
    assertThat(repository.redemptions(reward, store, DAY))
        .isEqualTo(new InMemoryInboxRepository.Redemptions(1, 7));
  }

  @Test
  void aRedemptionWithoutValidFieldsIsRecordedButNotCounted() {
    repository.knowReward(reward);
    repository.knowPartner(store);
    InboxEvent empty = new InboxEvent(UUID.randomUUID(), "redemption", AT, Map.of());
    InboxEvent negative = redemption(UUID.randomUUID(), AT, reward, store, -5);
    InboxEvent badId =
        new InboxEvent(
            UUID.randomUUID(),
            "redemption",
            AT,
            Map.of("rewardId", "x", "partnerId", store.toString(), "points", 5));

    assertThat(service.process(List.of(empty, negative, badId))).isEqualTo(new BatchResult(3, 0));

    assertThat(repository.redemptions(reward, store, DAY))
        .isEqualTo(new InMemoryInboxRepository.Redemptions(0, 0));
  }

  private InboxEvent redemption(UUID reward, UUID partner, Object points, Instant at) {
    return new InboxEvent(
        UUID.randomUUID(),
        "redemption",
        at,
        Map.of("rewardId", reward.toString(), "partnerId", partner.toString(), "points", points));
  }

  @Test
  void aRedemptionIsCountedForTheRewardAndTheStoreOnTheBucharestDay() {
    UUID reward = UUID.randomUUID();
    UUID partner = UUID.randomUUID();
    repository.knowReward(reward, partner);

    service.process(
        List.of(
            redemption(reward, partner, 150, Instant.parse("2026-11-29T22:30:00Z")),
            redemption(reward, partner, 150, Instant.parse("2026-11-30T08:00:00Z"))));

    LocalDate day = LocalDate.parse("2026-11-30");
    assertThat(repository.redemptionCount(reward, partner, day)).isEqualTo(2);
    assertThat(repository.pointsSpent(reward, partner, day)).isEqualTo(300);
    assertThat(repository.redemptionCount(reward, partner, LocalDate.parse("2026-11-29"))).isZero();
  }

  @Test
  void aRedemptionBatchSentTwiceIsCountedOnce() {
    UUID reward = UUID.randomUUID();
    UUID partner = UUID.randomUUID();
    repository.knowReward(reward, partner);
    List<InboxEvent> batch =
        List.of(redemption(reward, partner, 50, Instant.parse("2026-11-29T10:00:00Z")));

    service.process(batch);
    service.process(batch);

    assertThat(repository.redemptionCount(reward, partner, LocalDate.parse("2026-11-29")))
        .isEqualTo(1);
  }

  @Test
  void aRedemptionForAnUnknownRewardOrWithBadFieldsIsRecordedButNotCounted() {
    UUID reward = UUID.randomUUID();
    UUID partner = UUID.randomUUID();
    Instant at = Instant.parse("2026-11-29T10:00:00Z");

    BatchResult result =
        service.process(
            List.of(
                redemption(reward, partner, 10, at),
                new InboxEvent(
                    UUID.randomUUID(),
                    "redemption",
                    at,
                    Map.of("rewardId", "r1", "partnerId", "p1", "points", "x"))));

    assertThat(result).isEqualTo(new BatchResult(2, 0));
    assertThat(repository.redemptionCount(reward, partner, LocalDate.parse("2026-11-29"))).isZero();
  }

  @Test
  void anEmptyBatchIsRejected() {
    assertThatThrownBy(() -> service.process(List.of())).isInstanceOf(InvalidEventException.class);
  }

  @Test
  void moreThan500EventsAreRejectedAndNothingIsRecorded() {
    List<InboxEvent> batch =
        IntStream.range(0, 501)
            .mapToObj(i -> claim(UUID.randomUUID(), Instant.parse("2026-11-29T10:00:00Z")))
            .toList();

    assertThatThrownBy(() -> service.process(batch))
        .isInstanceOf(InvalidEventException.class)
        .hasMessageContaining("500");
    assertThat(repository.eventIds()).isEmpty();
  }

  @Test
  void exactly500EventsAreAccepted() {
    List<InboxEvent> batch =
        IntStream.range(0, 500)
            .mapToObj(i -> claim(UUID.randomUUID(), Instant.parse("2026-11-29T10:00:00Z")))
            .toList();

    assertThat(service.process(batch)).isEqualTo(new BatchResult(500, 0));
  }

  @Test
  void aClaimWithoutItsFieldsIsRejected() {
    InboxEvent noPoints =
        new InboxEvent(
            UUID.randomUUID(),
            "claim",
            Instant.now(),
            Map.of("attractionId", attraction.toString()));
    InboxEvent badId =
        new InboxEvent(
            UUID.randomUUID(), "claim", Instant.now(), Map.of("attractionId", "x", "points", 1));

    assertThatThrownBy(() -> service.process(List.of(noPoints)))
        .isInstanceOf(InvalidEventException.class);
    assertThatThrownBy(() -> service.process(List.of(badId)))
        .isInstanceOf(InvalidEventException.class);
  }

  @Test
  void aBadEventRejectsTheWholeBatch() {
    InboxEvent good = claim(UUID.randomUUID(), Instant.parse("2026-11-29T10:00:00Z"));
    InboxEvent bad = new InboxEvent(UUID.randomUUID(), "claim", Instant.now(), Map.of());

    assertThatThrownBy(() -> service.process(List.of(good, bad)))
        .isInstanceOf(InvalidEventException.class);
    assertThat(repository.eventIds()).isEmpty();
  }

  @Test
  void aPayloadWithUserIdentityIsRejected() {
    for (String field : List.of("userId", "user_id", "email", "sub", "accountId")) {
      InboxEvent event =
          new InboxEvent(
              UUID.randomUUID(),
              "claim",
              Instant.now(),
              Map.of("attractionId", attraction.toString(), "points", 1, field, "x"));

      assertThatThrownBy(() -> service.process(List.of(event)))
          .as(field)
          .isInstanceOf(InvalidEventException.class)
          .hasMessageContaining(field);
    }
    InboxEvent nested =
        new InboxEvent(
            UUID.randomUUID(),
            "redemption",
            Instant.now(),
            Map.of("meta", List.of(Map.of("userId", "u"))));
    assertThatThrownBy(() -> service.process(List.of(nested)))
        .isInstanceOf(InvalidEventException.class);
  }
}
