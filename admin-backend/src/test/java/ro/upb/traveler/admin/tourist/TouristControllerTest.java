package ro.upb.traveler.admin.tourist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryAuditLog;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;
import ro.upb.traveler.admin.touristclient.api.AppUsersApi;
import ro.upb.traveler.admin.touristclient.model.AppUserPage;
import ro.upb.traveler.admin.touristclient.model.AppUserSummary;
import ro.upb.traveler.admin.touristclient.model.AppUserSummary.StatusEnum;

/** /admin/tourists with a mocked client of the tourist backend. */
@WebMvcTest(
    controllers = TouristController.class,
    properties = "traveler.security.issuer=" + InMemoryStaffRepository.ISSUER)
@Import({SecurityConfig.class, TouristService.class, AdminTestBeans.class})
class TouristControllerTest {

  @Autowired private MockMvc mvc;
  @Autowired private AppUsersApi api;
  @Autowired private InMemoryAuditLog audit;

  private final UUID id = UUID.randomUUID();

  @BeforeEach
  void reset() {
    Mockito.reset(api);
    audit.reset();
  }

  private AppUserSummary account(StatusEnum status) {
    return new AppUserSummary()
        .id(id)
        .status(status)
        .createdAt(OffsetDateTime.parse("2026-11-02T08:15:00Z"))
        .lastLoginAt(OffsetDateTime.parse("2026-12-05T13:40:12Z"))
        .firstName("Ana")
        .lastName("Popescu")
        .phoneMasked("+40 7** *** 123");
  }

  private static AppUserPage page(List<AppUserSummary> items, int page, int size, long total) {
    return new AppUserPage()
        .items(items)
        .page(page)
        .size(size)
        .totalItems(total)
        .totalPages((int) ((total + size - 1) / size));
  }

  @Test
  void onlyTravelerAdministrationMayUseTheEndpoints() throws Exception {
    mvc.perform(get("/admin/tourists")).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(partner(), cityAdmin())) {
      mvc.perform(get("/admin/tourists").with(who)).andExpect(status().isForbidden());
      mvc.perform(post("/admin/tourists/" + id + "/deactivate").with(who))
          .andExpect(status().isForbidden());
      mvc.perform(post("/admin/tourists/" + id + "/reactivate").with(who))
          .andExpect(status().isForbidden());
    }
    verifyNoInteractions(api);
    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void theListPassesTheSearchAndThePageAndMapsTheAnswer() throws Exception {
    when(api.listAppUsers("ana", 1, 5))
        .thenReturn(page(List.of(account(StatusEnum.ACTIVE)), 1, 5, 6L));

    mvc.perform(
            get("/admin/tourists")
                .param("query", " ana ")
                .param("page", "1")
                .param("size", "5")
                .with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(id.toString()))
        .andExpect(jsonPath("$.items[0].firstName").value("Ana"))
        .andExpect(jsonPath("$.items[0].lastName").value("Popescu"))
        .andExpect(jsonPath("$.items[0].phoneMasked").value("+40 7** *** 123"))
        .andExpect(jsonPath("$.items[0].status").value("active"))
        .andExpect(jsonPath("$.items[0].createdAt").value("2026-11-02T08:15:00Z"))
        .andExpect(jsonPath("$.items[0].lastLoginAt").value("2026-12-05T13:40:12Z"))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.size").value(5))
        .andExpect(jsonPath("$.total").value(6));
  }

  @Test
  void theListDefaultsToTheFirstPageOfTwentyAndABlankQueryIsNoQuery() throws Exception {
    when(api.listAppUsers(null, 0, 20)).thenReturn(page(List.of(), 0, 20, 0L));

    mvc.perform(get("/admin/tourists").param("query", "  ").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isEmpty())
        .andExpect(jsonPath("$.total").value(0));
  }

  @Test
  void anAccountWithoutAProfileHasNullNames() throws Exception {
    AppUserSummary pending =
        new AppUserSummary()
            .id(id)
            .status(StatusEnum.PROFILE_PENDING)
            .createdAt(OffsetDateTime.parse("2026-11-02T08:15:00Z"));
    when(api.listAppUsers(null, 0, 20)).thenReturn(page(List.of(pending), 0, 20, 1L));

    mvc.perform(get("/admin/tourists").with(travelerAdmin()))
        .andExpect(jsonPath("$.items[0].firstName").value((Object) null))
        .andExpect(jsonPath("$.items[0].phoneMasked").value((Object) null))
        .andExpect(jsonPath("$.items[0].lastLoginAt").value((Object) null))
        .andExpect(jsonPath("$.items[0].status").value("profile_pending"));
  }

  @Test
  void invalidPagingIsA400BeforeAnythingIsAsked() throws Exception {
    for (String[] bad : new String[][] {{"size", "0"}, {"size", "101"}, {"page", "-1"}}) {
      mvc.perform(get("/admin/tourists").param(bad[0], bad[1]).with(travelerAdmin()))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(get("/admin/tourists").param("query", "x".repeat(101)).with(travelerAdmin()))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(api);
  }

  @Test
  void deactivatingAsksTheTouristBackendAndWritesOneAuditRowWithTheIdOnly() throws Exception {
    when(api.deactivateAppUser(id, null)).thenReturn(account(StatusEnum.DEACTIVATED));

    mvc.perform(post("/admin/tourists/" + id + "/deactivate").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.status").value("deactivated"));

    assertThat(audit.entries()).hasSize(1);
    InMemoryAuditLog.Entry row = audit.last();
    assertThat(row.action()).isEqualTo("tourist.status");
    assertThat(row.entityType()).isEqualTo("tourist");
    assertThat(row.entityId()).isEqualTo(id.toString());
    assertThat(row.details()).containsOnlyKeys("to").containsEntry("to", "deactivated");
    assertThat(row.toString()).doesNotContain("Ana", "Popescu", "123");
  }

  @Test
  void reactivatingWritesAnAuditRowToo() throws Exception {
    when(api.reactivateAppUser(id, null)).thenReturn(account(StatusEnum.ACTIVE));

    mvc.perform(post("/admin/tourists/" + id + "/reactivate").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("active"));

    assertThat(audit.last().action()).isEqualTo("tourist.status");
    assertThat(audit.last().details()).containsEntry("to", "active");
  }

  @Test
  void anUnknownTouristIs404AndNothingIsAudited() throws Exception {
    when(api.deactivateAppUser(any(), any()))
        .thenThrow(
            HttpClientErrorException.create(
                HttpStatus.NOT_FOUND,
                "Not Found",
                HttpHeaders.EMPTY,
                "{\"code\":\"APP_USER_NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8));

    mvc.perform(post("/admin/tourists/" + id + "/deactivate").with(travelerAdmin()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("TOURIST_NOT_FOUND"));

    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void whenTheTouristBackendDoesNotAnswerTheAnswerIs502AndNothingIsAudited() throws Exception {
    when(api.deactivateAppUser(any(), any())).thenThrow(new ResourceAccessException("refused"));
    when(api.reactivateAppUser(any(), any()))
        .thenThrow(
            HttpServerErrorException.create(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Unavailable",
                HttpHeaders.EMPTY,
                new byte[0],
                StandardCharsets.UTF_8));
    when(api.listAppUsers(any(), any(), any())).thenThrow(new ResourceAccessException("timeout"));

    mvc.perform(post("/admin/tourists/" + id + "/deactivate").with(travelerAdmin()))
        .andExpect(status().isBadGateway());
    mvc.perform(post("/admin/tourists/" + id + "/reactivate").with(travelerAdmin()))
        .andExpect(status().isBadGateway());
    mvc.perform(get("/admin/tourists").with(travelerAdmin())).andExpect(status().isBadGateway());

    assertThat(audit.entries()).isEmpty();
  }

  @Test
  void aRefusedServiceTokenIsA502NotA401() throws Exception {
    when(api.listAppUsers(any(), any(), any()))
        .thenThrow(
            HttpClientErrorException.create(
                HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null));

    mvc.perform(get("/admin/tourists").with(travelerAdmin())).andExpect(status().isBadGateway());
  }

  @Test
  void anIdThatIsNotAUuidIsA400() throws Exception {
    mvc.perform(post("/admin/tourists/not-a-uuid/deactivate").with(travelerAdmin()))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(api);
  }
}
