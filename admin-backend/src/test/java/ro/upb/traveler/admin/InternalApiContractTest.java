package ro.upb.traveler.admin;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.admin.attraction.Attraction;
import ro.upb.traveler.admin.attraction.AttractionStatus;
import ro.upb.traveler.admin.attraction.GeoPoint;
import ro.upb.traveler.admin.attraction.Translation;
import ro.upb.traveler.admin.identity.TouristIdentityService;
import ro.upb.traveler.admin.inbox.InboxService;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.reward.Reward;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAttractionRepository;
import ro.upb.traveler.admin.testsupport.InMemoryInboxRepository;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.ServiceTokens;

/**
 * Provider side of the contract between the backends: every answer of the internal API must be
 * valid for api/internal-api.yaml.
 */
@Tag("contract")
@WebMvcTest(InternalApiController.class)
@Import({
  SecurityConfig.class,
  InboxService.class,
  TouristIdentityService.class,
  AdminTestBeans.class
})
class InternalApiContractTest {

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryAttractionRepository attractions;
  @Autowired private InMemoryInboxRepository inbox;
  @Autowired private InMemoryRewardStore store;

  private final UUID open = UUID.randomUUID();
  private final UUID removed = UUID.randomUUID();

  @BeforeEach
  void storeAttractions() {
    attractions.reset();
    attractions.insert(
        new Attraction(
            open,
            AttractionStatus.OPEN,
            new GeoPoint(45.36009, 25.54273),
            10,
            15,
            100,
            false,
            null,
            1,
            null,
            3,
            new Translation("Castelul Peleș", "Castel în Sinaia", "Istoric", "Două surse"),
            new Translation("Peleș Castle", "A castle in Sinaia", null, "Two sources")),
        null);
    attractions.insert(
        new Attraction(
            removed,
            AttractionStatus.REMOVED,
            new GeoPoint(45.5155, 25.3673),
            20,
            30,
            150,
            true,
            "Drum închis",
            2,
            "attractions/" + removed + "/photo.webp",
            7,
            new Translation("Castelul Bran", "Castel", null, null),
            new Translation("Bran Castle", "Castle", null, null)),
        null);
  }

  @Test
  void statusAnswerMatchesTheContract() throws Exception {
    mvc.perform(get("/internal/v1/status").with(ServiceTokens.touristBackend()))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"));
  }

  @Test
  void allAttractionsAnswerMatchesTheContractAndLeavesOutTheSources() throws Exception {
    mvc.perform(get("/internal/v1/attractions").with(ServiceTokens.touristBackend()))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(7))
        .andExpect(jsonPath("$.attractions", hasSize(2)))
        .andExpect(jsonPath("$.attractions[0].id").value(open.toString()))
        .andExpect(jsonPath("$.attractions[0].translations.ro.history").value("Istoric"))
        .andExpect(jsonPath("$.attractions[1].status").value("removed"))
        .andExpect(content().string(not(Matchers.containsString("sources"))));
  }

  @Test
  void onlyAttractionsChangedSinceTheGivenVersionAreReturned() throws Exception {
    mvc.perform(
            get("/internal/v1/attractions")
                .with(ServiceTokens.touristBackend())
                .param("since", "3"))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(7))
        .andExpect(jsonPath("$.attractions", hasSize(1)))
        .andExpect(jsonPath("$.attractions[0].id").value(removed.toString()))
        .andExpect(
            jsonPath("$.attractions[0].photoKey").value("attractions/" + removed + "/photo.webp"));

    mvc.perform(
            get("/internal/v1/attractions")
                .with(ServiceTokens.touristBackend())
                .param("since", "7"))
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(7))
        .andExpect(jsonPath("$.attractions", hasSize(0)));
  }

  @Test
  void anEmptyTableHasVersionZero() throws Exception {
    attractions.reset();

    mvc.perform(get("/internal/v1/attractions").with(ServiceTokens.touristBackend()))
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.attractions", hasSize(0)));
  }

  private static final String EVENTS_REQUEST =
      """
      {"events":[{"eventId":"6c0a2f7e-3b1d-4f3e-9d0a-5d1c2b7a9e11","type":"claim",
      "occurredAt":"2026-11-29T10:15:30Z",
      "payload":{"attractionId":"0f8fad5b-d9cb-469f-a165-70867728950e","points":10,
      "claimedAt":"2026-11-29T10:15:30Z"}}]}
      """;

  @Test
  void eventsRequestAndAnswerExamplesMatchTheContract() {
    OpenApiInteractionValidator validator =
        OpenApiInteractionValidator.createFor("internal-api.yaml").build();

    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.post("/internal/v1/events")
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(EVENTS_REQUEST)
                .build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"accepted\":1,\"duplicates\":0}")
                .build());

    assertThat(report.hasErrors()).as(report.toString()).isFalse();
  }

  @Test
  void eventsRequestWithAnUnknownTypeIsInvalidForTheContract() {
    OpenApiInteractionValidator validator =
        OpenApiInteractionValidator.createFor("internal-api.yaml").build();

    ValidationReport report =
        validator.validateRequest(
            SimpleRequest.Builder.post("/internal/v1/events")
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(EVENTS_REQUEST.replace("\"claim\"", "\"teleport\""))
                .build());

    assertThat(report.hasErrors()).isTrue();
  }

  @Test
  void eventsAnswersMatchTheContract() throws Exception {
    UUID id = UUID.randomUUID();
    String body = EVENTS_REQUEST.replace("6c0a2f7e-3b1d-4f3e-9d0a-5d1c2b7a9e11", id.toString());
    inbox.reset();

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.accepted").value(1))
        .andExpect(jsonPath("$.duplicates").value(0));
    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.accepted").value(0))
        .andExpect(jsonPath("$.duplicates").value(1));
  }

  @Test
  void eventsRejectedBatchAnswersMatchTheContract() throws Exception {
    String claimWithUser =
        EVENTS_REQUEST.replace("\"points\":10", "\"points\":10,\"userId\":\"u\"");

    mvc.perform(
            post("/internal/v1/events")
                .with(ServiceTokens.touristBackend())
                .contentType(APPLICATION_JSON)
                .content(claimWithUser))
        .andExpect(status().isBadRequest())
        .andExpect(openApi().isValid("internal-api.yaml"));
  }

  private Reward coffee;
  private Reward closed;
  private Partner central;
  private Partner closedStore;

  /** Coffee (v1) at two stores, one of which removed it; a deactivated reward (v5). */
  private void storeRewards() {
    store.reset();
    central = store.addPartner(UUID.randomUUID(), "Cafe Central");
    closedStore = store.addPartner(UUID.randomUUID(), "Cafe Closed");
    coffee = store.addReward("Free coffee");
    closed = store.addReward("Old offer");
    store.rewardRepository.assign(coffee.id(), central.id());
    store.rewardRepository.assign(coffee.id(), closedStore.id());
    store.rewardRepository.assign(closed.id(), central.id());
    store.partnerRepository.updateStatus(closedStore.id(), Partner.DEACTIVATED);
    store.rewardRepository.update(
        closed
            .withActive(false)
            .withVersion(5)
            .withContent(
                "Old offer",
                "Gone",
                50,
                10,
                java.time.Instant.parse("2026-12-01T00:00:00Z"),
                java.time.Instant.parse("2027-01-01T00:00:00Z")));
    store.rewardRepository.markRemoved(
        closed.id(), central.id(), "The machine is broken", UUID.randomUUID());
  }

  @Test
  void rewardsAnswerMatchesTheContractAndShowsOnlyActiveLocations() throws Exception {
    storeRewards();

    mvc.perform(get("/internal/v1/rewards").with(ServiceTokens.touristBackend()))
        .andExpect(status().isOk())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(5))
        .andExpect(jsonPath("$.rewards", hasSize(2)))
        .andExpect(jsonPath("$.rewards[0].id").value(coffee.id().toString()))
        .andExpect(jsonPath("$.rewards[0].status").value("active"))
        .andExpect(jsonPath("$.rewards[0].pointCost").value(100))
        .andExpect(jsonPath("$.rewards[0].voucherValidDays").value(30))
        .andExpect(jsonPath("$.rewards[0].locations", hasSize(1)))
        .andExpect(jsonPath("$.rewards[0].locations[0].partnerId").value(central.id().toString()))
        .andExpect(jsonPath("$.rewards[0].locations[0].name").value("Cafe Central"))
        .andExpect(jsonPath("$.rewards[0].locations[0].address").value("Strada 1"))
        .andExpect(jsonPath("$.rewards[0].locations[0].location.lat").value(45.6))
        .andExpect(jsonPath("$.rewards[1].status").value("deactivated"))
        .andExpect(jsonPath("$.rewards[1].locations", hasSize(0)))
        .andExpect(jsonPath("$.rewards[1].availableFrom").value("2026-12-01T00:00:00Z"))
        .andExpect(content().string(not(Matchers.containsString("machine"))))
        .andExpect(content().string(not(Matchers.containsString("contact"))));
  }

  @Test
  void onlyRewardsChangedSinceTheGivenVersionAreReturned() throws Exception {
    storeRewards();

    mvc.perform(
            get("/internal/v1/rewards").with(ServiceTokens.touristBackend()).param("since", "2"))
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(5))
        .andExpect(jsonPath("$.rewards", hasSize(1)))
        .andExpect(jsonPath("$.rewards[0].id").value(closed.id().toString()));

    mvc.perform(
            get("/internal/v1/rewards").with(ServiceTokens.touristBackend()).param("since", "5"))
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.rewards", hasSize(0)));
  }

  @Test
  void noRewardsMeansVersionZero() throws Exception {
    store.reset();

    mvc.perform(get("/internal/v1/rewards").with(ServiceTokens.touristBackend()))
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.rewards", hasSize(0)));
  }

  @Autowired private ro.upb.traveler.admin.testsupport.FakeAuthentikClient authentik;

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder erase(
      Object subject) {
    return delete("/internal/v1/identities/" + subject).with(ServiceTokens.touristBackend());
  }

  @Test
  void deletingATouristIdentityMatchesTheContract() throws Exception {
    authentik.reset();
    var tourist = authentik.seedInPath("tourist@example.ro", "users");

    mvc.perform(erase(tourist.uuid()))
        .andExpect(status().isNoContent())
        .andExpect(openApi().isValid("internal-api.yaml"));
    // Again: already gone, still 204.
    mvc.perform(erase(tourist.uuid()))
        .andExpect(status().isNoContent())
        .andExpect(openApi().isValid("internal-api.yaml"));
    assertThat(authentik.userCount()).isZero();
  }

  @Test
  void refusingStaffAndAnUnreachableAuthentikMatchTheContract() throws Exception {
    authentik.reset();
    var staff =
        authentik.seedInPath(
            "staff@example.ro", ro.upb.traveler.admin.authentik.AuthentikUser.STAFF_PATH);
    var root = authentik.seedProtected("akadmin", true, "internal", "users");

    mvc.perform(erase(staff.uuid()))
        .andExpect(status().isConflict())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.code").value("STAFF_ACCOUNT"));
    mvc.perform(erase(root.uuid()))
        .andExpect(status().isConflict())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.code").value("PROTECTED_ACCOUNT"));
    assertThat(authentik.userCount()).isEqualTo(2);

    authentik.setDown(true);
    mvc.perform(erase(UUID.randomUUID()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(openApi().isValid("internal-api.yaml"))
        .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_UNAVAILABLE"));
    authentik.reset();
  }

  @Test
  void aSubjectThatIsNotAUuidIsABadRequest() throws Exception {
    mvc.perform(erase("not-a-uuid")).andExpect(status().isBadRequest());
  }
}
