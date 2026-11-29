package ro.upb.traveler.admin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.attraction.Attraction;
import ro.upb.traveler.admin.attraction.AttractionRepository;
import ro.upb.traveler.admin.attraction.ChangedAttractions;
import ro.upb.traveler.admin.attraction.Translation;
import ro.upb.traveler.admin.inbox.BatchResult;
import ro.upb.traveler.admin.inbox.InboxEvent;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.inbox.InvalidEventException;
import ro.upb.traveler.admin.internalapi.InternalApi;
import ro.upb.traveler.admin.internalapi.model.AttractionChanges;
import ro.upb.traveler.admin.internalapi.model.Event;
import ro.upb.traveler.admin.internalapi.model.EventBatch;
import ro.upb.traveler.admin.internalapi.model.EventBatchResult;
import ro.upb.traveler.admin.internalapi.model.EventPayload;
import ro.upb.traveler.admin.internalapi.model.GeoPoint;
import ro.upb.traveler.admin.internalapi.model.InternalAttraction;
import ro.upb.traveler.admin.internalapi.model.InternalAttractionTranslation;
import ro.upb.traveler.admin.internalapi.model.InternalAttractionTranslations;
import ro.upb.traveler.admin.internalapi.model.ServiceStatus;
import ro.upb.traveler.admin.web.ApiErrors;

/** Implements the internal API contract in api/internal-api.yaml. */
@RestController
class InternalApiController implements InternalApi {

  private final AttractionRepository attractions;
  private final InboxService inbox;

  InternalApiController(AttractionRepository attractions, InboxService inbox) {
    this.attractions = attractions;
    this.inbox = inbox;
  }

  @Override
  public ResponseEntity<ServiceStatus> getStatus() {
    return ResponseEntity.ok(
        new ServiceStatus().service("admin-backend").status(ServiceStatus.StatusEnum.UP));
  }

  /** The sources of the texts are never sent to the tourist backend. */
  @Override
  public ResponseEntity<AttractionChanges> getAttractions(Long since) {
    ChangedAttractions changed =
        attractions.findChangedSince(since == null ? Long.MIN_VALUE : since);
    return ResponseEntity.ok(
        new AttractionChanges()
            .version(changed.version())
            .attractions(
                changed.attractions().stream().map(InternalApiController::toContract).toList()));
  }

  /** Records a batch of events once, in one transaction (see {@link InboxService}). */
  @Override
  public ResponseEntity<EventBatchResult> postEvents(EventBatch batch) {
    List<InboxEvent> events =
        batch.getEvents().stream().map(InternalApiController::toEvent).toList();
    try {
      BatchResult result = inbox.process(events);
      return ResponseEntity.ok(
          new EventBatchResult().accepted(result.accepted()).duplicates(result.duplicates()));
    } catch (InvalidEventException e) {
      throw ApiErrors.of(HttpStatus.BAD_REQUEST, e.getMessage());
    }
  }

  private static InboxEvent toEvent(Event event) {
    EventPayload payload = event.getPayload();
    Map<String, Object> fields = new HashMap<>();
    if (payload.getAdditionalProperties() != null) {
      fields.putAll(payload.getAdditionalProperties());
    }
    if (payload.getAttractionId() != null) {
      fields.put("attractionId", payload.getAttractionId().toString());
    }
    if (payload.getPoints() != null) {
      fields.put("points", payload.getPoints());
    }
    if (payload.getClaimedAt() != null) {
      fields.put("claimedAt", payload.getClaimedAt().toString());
    }
    return new InboxEvent(
        event.getEventId(), event.getType().getValue(), event.getOccurredAt().toInstant(), fields);
  }

  private static InternalAttraction toContract(Attraction a) {
    return new InternalAttraction()
        .id(a.id())
        .status(InternalAttraction.StatusEnum.fromValue(a.status().value()))
        .location(new GeoPoint().lat(a.location().lat()).lon(a.location().lon()))
        .pointValue(a.pointValue())
        .visitMinutes(a.visitMinutes())
        .dangerRadiusM(a.dangerRadiusM())
        .dangerFlag(a.dangerFlag())
        .dangerMessage(a.dangerMessage())
        .qrVersion(a.qrVersion())
        .photoKey(a.photoKey())
        .version(a.version())
        .translations(
            new InternalAttractionTranslations().ro(toContract(a.ro())).en(toContract(a.en())));
  }

  private static InternalAttractionTranslation toContract(Translation t) {
    return new InternalAttractionTranslation()
        .name(t.name())
        .description(t.description())
        .history(t.history());
  }
}
