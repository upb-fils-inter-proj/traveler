package ro.upb.traveler.tourist.routes;

import java.util.UUID;

/** A stop of a generated route, with the point value of the moment the route was made. */
record RouteStop(
    UUID attractionId, int order, int pinnedPoints, String name, double lat, double lon) {}
