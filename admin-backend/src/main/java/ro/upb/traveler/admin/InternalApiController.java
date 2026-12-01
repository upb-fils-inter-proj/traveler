package ro.upb.traveler.admin;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.attraction.Attraction;
import ro.upb.traveler.admin.attraction.AttractionRepository;
import ro.upb.traveler.admin.attraction.ChangedAttractions;
import ro.upb.traveler.admin.attraction.Translation;
import ro.upb.traveler.admin.authentik.AuthentikException;
import ro.upb.traveler.admin.identity.TouristIdentityService;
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
import ro.upb.traveler.admin.internalapi.model.InternalReward;
import ro.upb.traveler.admin.internalapi.model.InternalRewardLocation;
import ro.upb.traveler.admin.internalapi.model.RewardChanges;
import ro.upb.traveler.admin.internalapi.model.ServiceStatus;
import ro.upb.traveler.admin.reward.ChangedRewards;
import ro.upb.traveler.admin.reward.RewardRepository;
import ro.upb.traveler.admin.web.ApiErrors;

/** Implements the internal API contract in api/internal-api.yaml. */
@RestController
class InternalApiController implements InternalApi {

  private final AttractionRepository attractions;
  private final RewardRepository rewards;
  private final InboxService inbox;
  private final TouristIdentityService identities;

  InternalApiController(
      AttractionRepository attractions,
      RewardRepository rewards,
      InboxService inbox,
      TouristIdentityService identities) {
    this.attractions = attractions;
    this.rewards = rewards;
    this.inbox = inbox;
    this.identities = identities;
  }

  /** Deletes the authentik identity of an erased tourist; 204 also when it is already gone. */
  @Override
  public ResponseEntity<Void> deleteTouristIdentity(UUID subject) {
    identities.delete(subject.toString());
    return ResponseEntity.noContent().build();
  }

  /** authentik did not answer: the tourist backend keeps the subject and tries again. */
  @ExceptionHandler(AuthentikException.class)
  ResponseEntity<ProblemDetail> identityProviderFailed(AuthentikException ex) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE, "The identity provider did not answer.");
    problem.setProperty("code", "IDENTITY_PROVIDER_UNAVAILABLE");
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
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
    // The route fields are typed in the contract, so they are not among the additional
    // properties: copy them as well, or the inbox would count no route inclusions.
    if (payload.getAttractionIds() != null) {
      fields.put("attractionIds", payload.getAttractionIds().stream().map(UUID::toString).toList());
    }
    if (payload.getDurationMinutes() != null) {
      fields.put("durationMinutes", payload.getDurationMinutes());
    }
    if (payload.getBonusPoints() != null) {
      fields.put("bonusPoints", payload.getBonusPoints());
    }
    return new InboxEvent(
        event.getEventId(), event.getType().getValue(), event.getOccurredAt().toInstant(), fields);
  }

  /** Removal reasons, accounts and contact emails are never sent to the tourist backend. */
  @Override
  public ResponseEntity<RewardChanges> getRewards(Long since) {
    ChangedRewards changed = rewards.findChangedSince(since == null ? Long.MIN_VALUE : since);
    return ResponseEntity.ok(
        new RewardChanges()
            .version(changed.version())
            .rewards(changed.rewards().stream().map(InternalApiController::toContract).toList()));
  }

  private static InternalReward toContract(ChangedRewards.WithLocations changed) {
    var r = changed.reward();
    return new InternalReward()
        .id(r.id())
        .status(InternalReward.StatusEnum.fromValue(r.status()))
        .title(r.title())
        .description(r.description())
        .pointCost(r.pointCost())
        .voucherValidDays(r.voucherValidDays())
        .availableFrom(
            r.availableFrom() == null
                ? null
                : OffsetDateTime.ofInstant(r.availableFrom(), ZoneOffset.UTC))
        .availableUntil(
            r.availableUntil() == null
                ? null
                : OffsetDateTime.ofInstant(r.availableUntil(), ZoneOffset.UTC))
        .version(r.version())
        .locations(
            changed.locations().stream()
                .map(l ->
                    new InternalRewardLocation()
                        .partnerId(l.partnerId())
                        .name(l.name())
                        .address(l.address())
                        .location(new GeoPoint().lat(l.location().lat()).lon(l.location().lon())))
                .toList());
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
