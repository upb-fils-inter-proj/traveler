package ro.upb.traveler.tourist.routes;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes the route events to the outbox. They are anonymous: attraction ids, the duration and the
 * bonus, never the user, the route id or the names. They go in the transaction of the change.
 */
@Component
class RouteEvents {

  private final JdbcClient jdbc;
  private final ObjectMapper json;

  RouteEvents(JdbcClient jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  void generated(List<UUID> attractionIds, int durationMinutes) {
    write("route_generated", payload(attractionIds, durationMinutes));
  }

  void completed(List<UUID> attractionIds, int durationMinutes, int bonusPoints) {
    Map<String, Object> payload = payload(attractionIds, durationMinutes);
    payload.put("bonusPoints", bonusPoints);
    write("route_completed", payload);
  }

  private static Map<String, Object> payload(List<UUID> attractionIds, int durationMinutes) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("attractionIds", attractionIds.stream().map(UUID::toString).toList());
    payload.put("durationMinutes", durationMinutes);
    return payload;
  }

  private void write(String type, Map<String, Object> payload) {
    try {
      jdbc.sql("insert into outbox_events (type, payload) values (:type, cast(:payload as jsonb))")
          .param("type", type)
          .param("payload", json.writeValueAsString(payload))
          .update();
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
