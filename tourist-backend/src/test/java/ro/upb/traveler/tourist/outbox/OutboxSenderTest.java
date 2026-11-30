package ro.upb.traveler.tourist.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClientException;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.Event;
import ro.upb.traveler.tourist.adminclient.model.EventBatch;
import ro.upb.traveler.tourist.adminclient.model.EventBatchResult;

class OutboxSenderTest {

  private static final ObjectMapper JSON = JsonMapper.builder().findAndAddModules().build();

  private final InMemoryOutbox outbox = new InMemoryOutbox();
  private final InternalApi admin = mock(InternalApi.class);
  private final MutableClock clock = new MutableClock(Instant.parse("2026-11-29T12:00:00Z"));

  private OutboxSender sender(int batchSize) {
    return new OutboxSender(
        outbox,
        admin,
        JSON,
        TransactionOperations.withoutTransaction(),
        clock,
        batchSize,
        Duration.ofSeconds(10),
        Duration.ofMinutes(5));
  }

  private static EventBatchResult accepted(int accepted, int duplicates) {
    return new EventBatchResult().accepted(accepted).duplicates(duplicates);
  }

  private OutboxSender sender;

  @BeforeEach
  void setUp() {
    sender = sender(500);
  }

  @Test
  void nothingToSendCallsNothing() {
    assertThat(sender.sendBatch()).isZero();

    verify(admin, never()).postEvents(any());
  }

  @Test
  void sendsTheUnsentRowsInOrderInOneBatchAndMarksThemSent() {
    OutboxEvent first = outbox.addClaim();
    OutboxEvent second = outbox.addClaim();
    when(admin.postEvents(any())).thenReturn(accepted(2, 0));

    assertThat(sender.sendBatch()).isEqualTo(2);

    ArgumentCaptor<EventBatch> batch = ArgumentCaptor.forClass(EventBatch.class);
    verify(admin).postEvents(batch.capture());
    List<Event> events = batch.getValue().getEvents();
    assertThat(events)
        .extracting(Event::getEventId)
        .containsExactly(first.eventId(), second.eventId());
    assertThat(events.get(0).getType()).isEqualTo(Event.TypeEnum.CLAIM);
    assertThat(events.get(0).getOccurredAt().toInstant()).isEqualTo(first.createdAt());
    assertThat(events.get(0).getPayload().getPoints()).isEqualTo(10);
    assertThat(outbox.sentIds()).containsExactlyInAnyOrder(first.id(), second.id());
    assertThat(outbox.unsent()).isZero();
  }

  @Test
  void aBatchHoldsAtMostTheBatchSizeAndTheRestGoesNext() {
    OutboxSender small = sender(2);
    for (int i = 0; i < 5; i++) {
      outbox.addClaim();
    }
    when(admin.postEvents(any())).thenReturn(accepted(2, 0), accepted(2, 0), accepted(1, 0));

    assertThat(small.sendBatch()).isEqualTo(2);
    assertThat(small.sendBatch()).isEqualTo(2);
    assertThat(small.sendBatch()).isEqualTo(1);
    assertThat(small.sendBatch()).isZero();

    assertThat(outbox.unsent()).isZero();
    verify(admin, times(3)).postEvents(any());
  }

  @Test
  void duplicatesAnsweredByTheAdminBackendCountAsDelivered() {
    outbox.addClaim();
    outbox.addClaim();
    when(admin.postEvents(any())).thenReturn(accepted(0, 2));

    assertThat(sender.sendBatch()).isEqualTo(2);
    assertThat(outbox.unsent()).isZero();
  }

  @Test
  void aFailureLeavesTheRowsUnsent() {
    outbox.addClaim();
    when(admin.postEvents(any())).thenThrow(new RestClientException("connection refused"));

    assertThat(sender.sendBatch()).isZero();

    assertThat(outbox.unsent()).isEqualTo(1);
    assertThat(outbox.sentIds()).isEmpty();
  }

  @Test
  void anAnswerThatDoesNotAddUpIsAFailure() {
    outbox.addClaim();
    outbox.addClaim();
    when(admin.postEvents(any())).thenReturn(accepted(1, 0));

    assertThat(sender.sendBatch()).isZero();
    assertThat(outbox.unsent()).isEqualTo(2);
  }

  @Test
  void anEmptyAnswerIsAFailure() {
    outbox.addClaim();
    when(admin.postEvents(any())).thenReturn(null);

    assertThat(sender.sendBatch()).isZero();
    assertThat(outbox.unsent()).isEqualTo(1);
  }

  @Test
  void afterAFailureTheSenderWaitsAndTheWaitDoublesUpToTheMaximum() {
    outbox.addClaim();
    when(admin.postEvents(any())).thenThrow(new RestClientException("down"));

    sender.sendBatch(); // fails, waits 10 s
    verify(admin, times(1)).postEvents(any());

    clock.advance(Duration.ofSeconds(9));
    sender.sendBatch();
    verify(admin, times(1)).postEvents(any());

    clock.advance(Duration.ofSeconds(1));
    sender.sendBatch(); // fails again, waits 20 s
    verify(admin, times(2)).postEvents(any());

    clock.advance(Duration.ofSeconds(19));
    sender.sendBatch();
    verify(admin, times(2)).postEvents(any());
    clock.advance(Duration.ofSeconds(1));
    sender.sendBatch(); // waits 40 s
    verify(admin, times(3)).postEvents(any());

    // 80, 160, 300 (the maximum), 300
    for (int waitSeconds : new int[] {40, 80, 160, 300, 300}) {
      clock.advance(Duration.ofSeconds(waitSeconds - 1));
      sender.sendBatch();
      clock.advance(Duration.ofSeconds(1));
      int before = (int) org.mockito.Mockito.mockingDetails(admin).getInvocations().size();
      sender.sendBatch();
      assertThat(org.mockito.Mockito.mockingDetails(admin).getInvocations().size())
          .isEqualTo(before + 1);
    }
  }

  @Test
  void aSuccessEndsTheWaitAndTheNextFailureStartsAgainAtTheBase() {
    outbox.addClaim();
    when(admin.postEvents(any()))
        .thenThrow(new RestClientException("down"))
        .thenThrow(new RestClientException("down"))
        .thenReturn(accepted(1, 0))
        .thenThrow(new RestClientException("down again"));

    sender.sendBatch(); // fails, 10 s
    clock.advance(Duration.ofSeconds(10));
    sender.sendBatch(); // fails, 20 s
    clock.advance(Duration.ofSeconds(20));
    assertThat(sender.sendBatch()).isEqualTo(1); // success
    outbox.addClaim();
    assertThat(sender.sendBatch()).isZero(); // fails again: no wait left over, waits 10 s
    clock.advance(Duration.ofSeconds(10));
    doReturn(accepted(1, 0)).when(admin).postEvents(any());

    assertThat(sender.sendBatch()).isEqualTo(1);
    assertThat(outbox.unsent()).isZero();
  }

  @Test
  void aRetryAfterAFailureSendsTheSameEventIds() {
    OutboxEvent event = outbox.addClaim();
    when(admin.postEvents(any()))
        .thenThrow(new RestClientException("timeout"))
        .thenReturn(accepted(1, 0));

    sender.sendBatch();
    clock.advance(Duration.ofSeconds(10));
    assertThat(sender.sendBatch()).isEqualTo(1);

    ArgumentCaptor<EventBatch> batches = ArgumentCaptor.forClass(EventBatch.class);
    verify(admin, times(2)).postEvents(batches.capture());
    assertThat(batches.getAllValues())
        .allSatisfy(b ->
            assertThat(b.getEvents())
                .extracting(Event::getEventId)
                .containsExactly(event.eventId()));
  }

  @Test
  void aPayloadWithAUserFieldIsNeverSent() {
    outbox.addClaim();
    outbox.add(
        "claim",
        "{\"attractionId\":\"0f8fad5b-d9cb-469f-a165-70867728950e\",\"points\":10,"
            + "\"userId\":\"6c0a2f7e-3b1d-4f3e-9d0a-5d1c2b7a9e11\"}");

    assertThat(sender.sendBatch()).isZero();

    verify(admin, never()).postEvents(any());
    assertThat(outbox.unsent()).isEqualTo(2);
  }

  @Test
  void theRequestBodyHasNoUserIdentity() throws Exception {
    outbox.addClaim();
    when(admin.postEvents(any())).thenReturn(accepted(1, 0));

    sender.sendBatch();

    ArgumentCaptor<EventBatch> batch = ArgumentCaptor.forClass(EventBatch.class);
    verify(admin).postEvents(batch.capture());
    String body = JSON.writeValueAsString(batch.getValue()).toLowerCase();
    assertThat(body).doesNotContain("user", "email", "subject", "account");
    assertThat(body).contains("attractionid", "points", "claimedat");
  }

  @Test
  void aNewEventTypeIsSentWithItsPayloadFields() {
    outbox.add("redemption", "{\"rewardId\":\"abc\",\"points\":50}");
    when(admin.postEvents(any())).thenReturn(accepted(1, 0));

    assertThat(sender.sendBatch()).isEqualTo(1);

    ArgumentCaptor<EventBatch> batch = ArgumentCaptor.forClass(EventBatch.class);
    verify(admin).postEvents(batch.capture());
    Event event = batch.getValue().getEvents().get(0);
    assertThat(event.getType()).isEqualTo(Event.TypeEnum.REDEMPTION);
    assertThat(event.getPayload().getAdditionalProperties()).containsEntry("rewardId", "abc");
  }

  @Test
  void theScheduleIsEveryFiveSecondsByDefaultAndTheJobIsLocked() throws Exception {
    var method = OutboxSender.class.getMethod("scheduled");
    var scheduled = method.getAnnotation(org.springframework.scheduling.annotation.Scheduled.class);
    var lock = method.getAnnotation(net.javacrumbs.shedlock.spring.annotation.SchedulerLock.class);

    assertThat(scheduled.fixedDelayString()).isEqualTo("${traveler.outbox.interval:5s}");
    assertThat(
            org.springframework.format.datetime.standard.DurationFormatterUtils.detectAndParse(
                "5s"))
        .isEqualTo(Duration.ofSeconds(5));
    assertThat(lock.name()).isEqualTo("outbox-sender");
  }
}
