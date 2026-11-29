package ro.upb.traveler.admin.attraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAttractionRepository;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;
import ro.upb.traveler.admin.touristclient.api.AttractionsApi;
import ro.upb.traveler.admin.touristclient.model.DangerRequest;
import ro.upb.traveler.admin.touristclient.model.DangerResult;

/**
 * PUT /admin/attractions/{id}/danger: validation, the saved flag, the version, the audit row and
 * the call to the tourist backend (a mock of the generated client): immediate and pending.
 */
@WebMvcTest(DangerController.class)
@Import({SecurityConfig.class, AttractionService.class, DangerService.class, AdminTestBeans.class})
class DangerEndpointTest {

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryAttractionRepository attractions;
  @Autowired private InMemoryAuditLog audit;
  @MockitoBean private AttractionsApi tourist;

  private final UUID id = UUID.randomUUID();

  @BeforeEach
  void reset() {
    attractions.reset();
    audit.reset();
    attractions.insert(
        new Attraction(
            id,
            AttractionStatus.OPEN,
            new GeoPoint(45.36, 25.54),
            10,
            15,
            100,
            false,
            null,
            3,
            null,
            attractions.nextVersion(),
            new Translation("Peleș", "Castel", null, null),
            new Translation("Peles", "Castle", null, null)),
        null);
  }

  private ResultActions call(UUID attraction, RequestPostProcessor who, String body)
      throws Exception {
    return mvc.perform(
        put("/admin/attractions/" + attraction + "/danger")
            .with(who)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions flag(String body) throws Exception {
    return call(id, cityAdmin(), body);
  }

  private static final String FLAG =
      "{\"dangerFlag\":true,\"dangerMessage\":\"Drum închis din cauza unei alunecări de teren\","
          + "\"dangerRadiusM\":150}";

  @Test
  void flaggingSavesTheFlagBumpsTheVersionAndReportsTheImmediateResult() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(12).pointsAwarded(120));

    flag(FLAG)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attraction.id").value(id.toString()))
        .andExpect(jsonPath("$.attraction.dangerFlag").value(true))
        .andExpect(
            jsonPath("$.attraction.dangerMessage")
                .value("Drum închis din cauza unei alunecări de teren"))
        .andExpect(jsonPath("$.attraction.dangerRadiusM").value(150))
        .andExpect(jsonPath("$.attraction.version").value(2))
        .andExpect(jsonPath("$.propagation.status").value("immediate"))
        .andExpect(jsonPath("$.propagation.affectedTourists").value(12))
        .andExpect(jsonPath("$.propagation.pointsAwarded").value(120));

    Attraction stored = attractions.findById(id).orElseThrow();
    assertThat(stored.dangerFlag()).isTrue();
    assertThat(stored.version()).isEqualTo(2);
    // Nothing else changed.
    assertThat(stored.qrVersion()).isEqualTo(3);
    assertThat(stored.pointValue()).isEqualTo(10);

    ArgumentCaptor<DangerRequest> request = forClass(DangerRequest.class);
    ArgumentCaptor<String> key = forClass(String.class);
    verify(tourist).applyDangerFlag(eq(id), request.capture(), key.capture());
    assertThat(request.getValue().getDangerFlag()).isTrue();
    assertThat(request.getValue().getDangerMessage())
        .isEqualTo("Drum închis din cauza unei alunecări de teren");
    assertThat(request.getValue().getDangerRadiusM()).isEqualTo(150);
    assertThat(key.getValue()).isEqualTo("danger-" + id + "-2");
  }

  @Test
  void theTouristBackendIsCalledAfterTheFlagIsSaved() throws Exception {
    AtomicReference<Boolean> flagAtCallTime = new AtomicReference<>();
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenAnswer(call -> {
          flagAtCallTime.set(attractions.findById(id).orElseThrow().dangerFlag());
          return new DangerResult().affectedTourists(0).pointsAwarded(0);
        });

    flag(FLAG).andExpect(status().isOk());

    assertThat(flagAtCallTime.get()).isTrue();
    assertThat(audit.entries()).hasSize(1);
  }

  @Test
  void theChangeIsAuditedWithoutAnythingSecret() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(0).pointsAwarded(0));

    flag(FLAG).andExpect(status().isOk());

    InMemoryAuditLog.Entry entry = audit.last();
    assertThat(entry.action()).isEqualTo("attraction.danger");
    assertThat(entry.entityType()).isEqualTo("attraction");
    assertThat(entry.entityId()).isEqualTo(id.toString());
    assertThat(entry.actorStaffId()).isEqualTo(InMemoryStaffRepository.CITY_ADMIN.id());
    assertThat(entry.details())
        .containsOnlyKeys("dangerFlag", "dangerMessage", "dangerRadiusM")
        .containsEntry("dangerFlag", Map.of("from", false, "to", true))
        .containsEntry("dangerRadiusM", Map.of("from", 100, "to", 150));
  }

  @Test
  void aTouristBackendThatIsDownDoesNotFailTheRequestAndTheStatusIsPending() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenThrow(new ResourceAccessException("Connection refused"));

    flag(FLAG)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attraction.dangerFlag").value(true))
        .andExpect(jsonPath("$.propagation.status").value("pending"))
        .andExpect(jsonPath("$.propagation.affectedTourists").isEmpty())
        .andExpect(jsonPath("$.propagation.pointsAwarded").isEmpty());

    assertThat(attractions.findById(id).orElseThrow().dangerFlag()).isTrue();
    assertThat(audit.last().action()).isEqualTo("attraction.danger");
  }

  @Test
  void anErrorAnswerOfTheTouristBackendIsPendingToo() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenThrow(
            HttpServerErrorException.create(
                HttpStatus.SERVICE_UNAVAILABLE, "unavailable", null, null, null));

    flag(FLAG)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.propagation.status").value("pending"));
  }

  @Test
  void clearingDropsTheMessageAndKeepsTheRadius() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(0).pointsAwarded(0));
    flag(FLAG).andExpect(status().isOk());

    call(id, travelerAdmin(), "{\"dangerFlag\":false,\"dangerMessage\":\"ignored\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attraction.dangerFlag").value(false))
        .andExpect(jsonPath("$.attraction.dangerMessage").isEmpty())
        .andExpect(jsonPath("$.attraction.dangerRadiusM").value(150))
        .andExpect(jsonPath("$.attraction.version").value(3))
        .andExpect(jsonPath("$.propagation.status").value("immediate"));

    ArgumentCaptor<DangerRequest> request = forClass(DangerRequest.class);
    verify(tourist, org.mockito.Mockito.times(2)).applyDangerFlag(eq(id), request.capture(), any());
    DangerRequest cleared = request.getAllValues().get(1);
    assertThat(cleared.getDangerFlag()).isFalse();
    assertThat(cleared.getDangerMessage()).isNull();
    assertThat(cleared.getDangerRadiusM()).isEqualTo(150);
    assertThat(audit.last().actorStaffId()).isEqualTo(InMemoryStaffRepository.TRAVELER_ADMIN.id());
  }

  @Test
  void aRadiusLeftOutKeepsTheCurrentOne() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(0).pointsAwarded(0));

    flag("{\"dangerFlag\":true,\"dangerMessage\":\"Pericol\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attraction.dangerRadiusM").value(100));
  }

  @Test
  void aFlagNeedsAMessage() throws Exception {
    flag("{\"dangerFlag\":true}")
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[*].field", hasItem("dangerMessage")));
    flag("{\"dangerFlag\":true,\"dangerMessage\":\"   \"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[*].field", hasItem("dangerMessage")));

    verifyNoInteractions(tourist);
    assertThat(audit.entries()).isEmpty();
    assertThat(attractions.findById(id).orElseThrow().dangerFlag()).isFalse();
  }

  @Test
  void theMessageHasAtMost500Characters() throws Exception {
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(0).pointsAwarded(0));
    flag("{\"dangerFlag\":true,\"dangerMessage\":\"" + "x".repeat(500) + "\"}")
        .andExpect(status().isOk());

    flag("{\"dangerFlag\":true,\"dangerMessage\":\"" + "x".repeat(501) + "\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[*].field", hasItem("dangerMessage")));
  }

  @Test
  void theRadiusIsBetween10And2000() throws Exception {
    for (int radius : new int[] {9, 2001, -5}) {
      flag("{\"dangerFlag\":true,\"dangerMessage\":\"x\",\"dangerRadiusM\":" + radius + "}")
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[*].field", hasItem("dangerRadiusM")));
    }
    when(tourist.applyDangerFlag(eq(id), any(), any()))
        .thenReturn(new DangerResult().affectedTourists(0).pointsAwarded(0));
    for (int radius : new int[] {10, 2000}) {
      flag("{\"dangerFlag\":true,\"dangerMessage\":\"x\",\"dangerRadiusM\":" + radius + "}")
          .andExpect(status().isOk());
    }
  }

  @Test
  void theFlagIsRequired() throws Exception {
    flag("{\"dangerMessage\":\"x\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[*].field", hasItem("dangerFlag")));
  }

  @Test
  void aRemovedAttractionIsRefusedWith409() throws Exception {
    attractions.update(attractions.findById(id).orElseThrow().withStatus(AttractionStatus.REMOVED));

    flag(FLAG).andExpect(status().isConflict());

    verify(tourist, never()).applyDangerFlag(any(), any(), any());
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void anUnknownAttractionIs404() throws Exception {
    call(UUID.randomUUID(), cityAdmin(), FLAG).andExpect(status().isNotFound());
  }

  @Test
  void aPartnerMayNotFlag() throws Exception {
    call(id, partner(), FLAG).andExpect(status().isForbidden());

    verifyNoInteractions(tourist);
  }

  @Test
  void withoutATokenTheAnswerIs401() throws Exception {
    mvc.perform(
            put("/admin/attractions/" + id + "/danger")
                .contentType(MediaType.APPLICATION_JSON)
                .content(FLAG))
        .andExpect(status().isUnauthorized());
  }
}
