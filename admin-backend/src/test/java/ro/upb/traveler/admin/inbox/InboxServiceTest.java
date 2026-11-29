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

  @Test
  void otherTypesAreRecordedWithoutStatistics() {
    InboxEvent event =
        new InboxEvent(
            UUID.randomUUID(), "redemption", Instant.parse("2026-11-29T10:00:00Z"), Map.of());

    assertThat(service.process(List.of(event))).isEqualTo(new BatchResult(1, 0));
    assertThat(repository.eventIds()).containsExactly(event.eventId());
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
    assertThat(repository.redemptions(reward, partner, day)).isEqualTo(2);
    assertThat(repository.pointsSpent(reward, partner, day)).isEqualTo(300);
    assertThat(repository.redemptions(reward, partner, LocalDate.parse("2026-11-29"))).isZero();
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

    assertThat(repository.redemptions(reward, partner, LocalDate.parse("2026-11-29"))).isEqualTo(1);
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
    assertThat(repository.redemptions(reward, partner, LocalDate.parse("2026-11-29"))).isZero();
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
