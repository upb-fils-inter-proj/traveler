package ro.upb.traveler.tourist.routes;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;
import ro.upb.traveler.tourist.features.Feature;
import ro.upb.traveler.tourist.features.RequiresFeature;

/** Recommended routes: generate (also refresh and a new duration), read and dismiss. */
@RestController
@RequiresFeature(Feature.ROUTES)
class RouteController {

  private final RouteService routes;

  RouteController(RouteService routes) {
    this.routes = routes;
  }

  /**
   * 201 with the new route; 200 with no stops and a {@code reason} when nothing is in reach. Either
   * way the previous active route is ended. {@code lang} (ro or en) is the language of the stop
   * names, which are stored with the route.
   */
  @PostMapping("/routes")
  ResponseEntity<RouteDto> generate(
      CurrentUser user,
      @RequestBody RouteRequest request,
      @RequestParam(defaultValue = "ro") String lang) {
    RouteDto route = routes.generate(user.id(), request.position(), request.minutes(), lang);
    return ResponseEntity.status(route.isEmpty() ? HttpStatus.OK : HttpStatus.CREATED).body(route);
  }

  /** The active route with the claimed state of each stop, or 204 when there is none. */
  @GetMapping("/routes/current")
  ResponseEntity<RouteDto> current(CurrentUser user) {
    return routes
        .current(user.id())
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  /** Dismisses the active route without penalty; 204 also when there was none. */
  @DeleteMapping("/routes/current")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void dismiss(CurrentUser user) {
    routes.dismiss(user.id());
  }
}
