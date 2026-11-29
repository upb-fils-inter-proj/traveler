package ro.upb.traveler.tourist.attractions;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/** An attraction as the app gets it. {@code distanceM} is only there when a position was sent. */
record AttractionDto(
    UUID id,
    String status,
    Location location,
    int pointValue,
    int visitMinutes,
    boolean dangerFlag,
    String dangerMessage,
    int dangerRadiusM,
    String name,
    String description,
    String history,
    String photoUrl,
    boolean claimed,
    @JsonInclude(JsonInclude.Include.NON_NULL) Double distanceM) {

  record Location(double lat, double lon) {}
}
