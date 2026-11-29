package ro.upb.traveler.tourist.routes;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ro.upb.traveler.tourist.attractions.Coordinates;
import ro.upb.traveler.tourist.attractions.RouteCandidate;
import ro.upb.traveler.tourist.attractions.RouteCandidateSource;
import ro.upb.traveler.tourist.routes.RouteDto.LocationDto;
import ro.upb.traveler.tourist.routes.RouteDto.StopDto;
import ro.upb.traveler.tourist.routes.RouteRepository.StoredRoute;

/**
 * Generates, shows and dismisses the route of a tourist. A route lasts until the end of the local
 * day: older active routes are ended as {@code expired} whenever the user generates, reads or
 * claims (no job needed).
 */
@Service
class RouteService {

  static final ZoneId ZONE = ZoneId.of("Europe/Bucharest");

  private final RouteCandidateSource candidates;
  private final RouteRepository routes;
  private final RouteEvents events;
  private final Clock clock;
  private final RouteGenerator generator = new RouteGenerator();

  RouteService(
      RouteCandidateSource candidates, RouteRepository routes, RouteEvents events, Clock clock) {
    this.candidates = candidates;
    this.routes = routes;
    this.events = events;
    this.clock = clock;
  }

  /** The local date (Europe/Bucharest) of now. */
  static LocalDate today(Clock clock) {
    return clock.instant().atZone(ZONE).toLocalDate();
  }

  /**
   * Makes a new route and replaces the active one (ended as {@code dismissed}, no penalty). When
   * nothing is in reach the active route is still ended and the answer has no stops and a reason.
   */
  @Transactional
  RouteDto generate(UUID userId, Coordinates position, int minutes, String lang) {
    routes.lockProfile(userId);
    LocalDate today = today(clock);
    routes.expireOld(userId, today);
    List<RouteCandidate> available = candidates.candidates(userId, lang);
    RouteGenerator.Result result =
        generator.generate(position.lat(), position.lon(), available, minutes);

    routes.endActive(userId, "dismissed");
    if (result.stops().isEmpty()) {
      return RouteDto.empty(minutes);
    }
    UUID id = UUID.randomUUID();
    routes.insert(
        id, userId, minutes, result.totalMinutes(), today, clock.instant(), result.stops());
    events.generated(result.stops().stream().map(RouteStop::attractionId).toList(), minutes);
    List<StopDto> stops =
        result.stops().stream()
            .map(s ->
                new StopDto(
                    s.attractionId(),
                    s.order(),
                    s.pinnedPoints(),
                    new LocationDto(s.lat(), s.lon()),
                    s.name(),
                    false))
            .toList();
    return new RouteDto(
        id, minutes, result.totalMinutes(), expiresAt(today), stops.size(), stops, null);
  }

  /** The active route of today, or empty. */
  @Transactional
  Optional<RouteDto> current(UUID userId) {
    routes.expireOld(userId, today(clock));
    return routes.findActive(userId).map(RouteService::toDto);
  }

  /** Ends the active route as dismissed, at once and without penalty. */
  @Transactional
  void dismiss(UUID userId) {
    routes.expireOld(userId, today(clock));
    routes.endActive(userId, "dismissed");
  }

  private static RouteDto toDto(StoredRoute route) {
    List<StopDto> stops =
        route.stops().stream()
            .map(s ->
                new StopDto(
                    s.attractionId(),
                    s.position(),
                    s.pinnedPoints(),
                    s.lat() == null || s.lon() == null ? null : new LocationDto(s.lat(), s.lon()),
                    s.name(),
                    s.claimed()))
            .toList();
    int left = (int) stops.stream().filter(s -> !s.claimed()).count();
    return new RouteDto(
        route.id(),
        route.targetMinutes(),
        route.totalMinutes(),
        expiresAt(route.routeDate()),
        left,
        stops,
        null);
  }

  /** The end of the local day of the route: midnight, the start of the next day. */
  private static OffsetDateTime expiresAt(LocalDate day) {
    return day.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
  }
}
