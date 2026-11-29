package ro.upb.traveler.tourist.attractions;

import java.util.UUID;

/**
 * An attraction a route may include: open, not dangerous and not claimed by the user, with the name
 * in the language of the request.
 */
public record RouteCandidate(
    UUID id, String name, double lat, double lon, int pointValue, int visitMinutes) {}
