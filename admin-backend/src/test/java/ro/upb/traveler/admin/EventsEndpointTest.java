package ro.upb.traveler.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAttractionRepository;
import ro.upb.traveler.admin.testsupport.InMemoryInboxRepository;
import ro.upb.traveler.admin.testsupport.ServiceTokens;

@WebMvcTest(InternalApiController.class)
@Import({
  SecurityConfig.class,
  InboxService.class,
  TouristIdentityService.class,
  AdminTestBeans.class
})
class EventsEndpointTest {

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryInboxRepository inbox;
  @Autowired private InMemoryAttractionRepository attractions;

  private final UUID attraction = UUID.randomUUID();

  @BeforeEach
  void reset() {
    inbox.reset();
    attractions.reset();
    inbox.knowAttraction(attraction);
  }

  private String claim(UUID id, String extra) {
    return """
    {"eventId":"%s","type":"claim","occurredAt":"2026-11-29T10:15:30Z",
     "payload":{"attractionId":"%s","points":10,"claimedAt":"2026-11-29T10:15:30Z"%s}}
    """
        .formatted(id, attraction, extra);
  }

  private ResultActions send(String body) throws Exception {
    return mvc.perform(
        post("/internal/v1/events")
            .with(ServiceTokens.touristBackend())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  @Test
  void aNewClaimIsAcceptedAndCounted() throws Exception {
    send("{\"events\":[" + claim(UUID.randomUUID(), "") + "]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(1))
        .andExpect(jsonPath("$.duplicates").value(0));

    assertThat(inbox.claims(attraction, LocalDate.parse("2026-11-29"))).isEqualTo(1);
  }

  @Test
  void aRouteEventCountsItsAttractionsThroughTheEndpoint() throws Exception {
    // attractionIds is a typed field of the contract, not an additional property.
    String route =
        """
        {"eventId":"%s","type":"route_generated","occurredAt":"2026-11-29T10:15:30Z",
         "payload":{"attractionIds":["%s"],"durationMinutes":60}}
        """
            .formatted(UUID.randomUUID(), attraction);

    send("{\"events\":[" + route + "]}").andExpect(status().isOk());

    assertThat(inbox.routeInclusions(attraction, LocalDate.parse("2026-11-29"))).isEqualTo(1);
    assertThat(inbox.routesGenerated(LocalDate.parse("2026-11-29"))).isEqualTo(1);
  }

  @Test
  void theSameBatchTwiceIsCountedOnce() throws Exception {
    String body = "{\"events\":[" + claim(UUID.randomUUID(), "") + "]}";

    send(body).andExpect(jsonPath("$.accepted").value(1));
    send(body)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(0))
        .andExpect(jsonPath("$.duplicates").value(1));

    assertThat(inbox.claims(attraction, LocalDate.parse("2026-11-29"))).isEqualTo(1);
  }

  @Test
  void anUnknownTypeIsABadRequest() throws Exception {
    send("""
    {"events":[{"eventId":"%s","type":"teleport","occurredAt":"2026-11-29T10:15:30Z",
     "payload":{}}]}
    """
            .formatted(UUID.randomUUID()))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

    assertThat(inbox.eventIds()).isEmpty();
  }

  @Test
  void moreThan500EventsAreABadRequest() throws Exception {
    String events =
        IntStream.range(0, 501)
            .mapToObj(i -> claim(UUID.randomUUID(), ""))
            .collect(Collectors.joining(","));

    send("{\"events\":[" + events + "]}").andExpect(status().isBadRequest());

    assertThat(inbox.eventIds()).isEmpty();
  }

  @Test
  void anEmptyBatchIsABadRequest() throws Exception {
    send("{\"events\":[]}").andExpect(status().isBadRequest());
  }

  @Test
  void aMissingEventIdIsABadRequest() throws Exception {
    send("""
    {"events":[{"type":"claim","occurredAt":"2026-11-29T10:15:30Z","payload":{}}]}
    """)
        .andExpect(status().isBadRequest());
  }

  @Test
  void aClaimWithoutItsAttractionIsABadRequest() throws Exception {
    send("""
    {"events":[{"eventId":"%s","type":"claim","occurredAt":"2026-11-29T10:15:30Z",
     "payload":{"points":3}}]}
    """
            .formatted(UUID.randomUUID()))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("attractionId")));
  }

  @Test
  void aPayloadWithAUserIdIsRejectedAndNothingIsRecorded() throws Exception {
    String good = claim(UUID.randomUUID(), "");
    String bad = claim(UUID.randomUUID(), ",\"userId\":\"" + UUID.randomUUID() + "\"");

    send("{\"events\":[" + good + "," + bad + "]}").andExpect(status().isBadRequest());

    assertThat(inbox.eventIds()).isEmpty();
  }

  @Test
  void nullClaimFieldsOfAnotherTypeAreIgnored() throws Exception {
    send("""
    {"events":[{"eventId":"%s","type":"redemption","occurredAt":"2026-11-29T10:15:30Z",
     "payload":{"attractionId":null,"points":null,"claimedAt":null,"rewardId":"r1"}}]}
    """
            .formatted(UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accepted").value(1));
  }
}
