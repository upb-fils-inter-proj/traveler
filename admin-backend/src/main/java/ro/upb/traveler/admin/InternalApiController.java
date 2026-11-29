package ro.upb.traveler.admin;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.attraction.Attraction;
import ro.upb.traveler.admin.attraction.AttractionRepository;
import ro.upb.traveler.admin.attraction.ChangedAttractions;
import ro.upb.traveler.admin.attraction.Translation;
import ro.upb.traveler.admin.internalapi.InternalApi;
import ro.upb.traveler.admin.internalapi.model.AttractionChanges;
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

/** Implements the internal API contract in api/internal-api.yaml. */
@RestController
class InternalApiController implements InternalApi {

  private final AttractionRepository attractions;
  private final RewardRepository rewards;

  InternalApiController(AttractionRepository attractions, RewardRepository rewards) {
    this.attractions = attractions;
    this.rewards = rewards;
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
