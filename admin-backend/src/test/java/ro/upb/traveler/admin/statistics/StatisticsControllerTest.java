package ro.upb.traveler.admin.statistics;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository.Row;

@WebMvcTest(StatisticsController.class)
@Import({SecurityConfig.class, StatisticsService.class, AdminTestBeans.class})
class StatisticsControllerTest {

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryStatisticsRepository repository;

  private final UUID castle = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    repository.reset();
    repository.attraction(castle, "Castle");
    repository.attractionRows.add(new Row(castle, LocalDate.parse("2026-11-10"), 4, 2));
  }

  @Test
  void answersTheContractShapeAndFillsTheZeroDays() throws Exception {
    mvc.perform(
            get("/admin/statistics")
                .param("attractionId", castle.toString())
                .param("from", "2026-11-09")
                .param("to", "2026-11-11")
                .with(cityAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.from").value("2026-11-09"))
        .andExpect(jsonPath("$.to").value("2026-11-11"))
        .andExpect(jsonPath("$.attractions", hasSize(1)))
        .andExpect(jsonPath("$.attractions[0].attractionId").value(castle.toString()))
        .andExpect(jsonPath("$.attractions[0].name").value("Castle"))
        .andExpect(jsonPath("$.attractions[0].claims").value(4))
        .andExpect(jsonPath("$.attractions[0].routeInclusions").value(2))
        .andExpect(jsonPath("$.days", hasSize(3)))
        .andExpect(jsonPath("$.days[0].day").value("2026-11-09"))
        .andExpect(jsonPath("$.days[0].claims").value(0))
        .andExpect(jsonPath("$.days[1].claims").value(4))
        .andExpect(jsonPath("$.days[1].routeInclusions").value(2))
        .andExpect(jsonPath("$.days[1].redemptions").value(0))
        .andExpect(jsonPath("$.totals.claims").value(4))
        .andExpect(jsonPath("$.totals.routeInclusions").value(2))
        .andExpect(jsonPath("$.totals.redemptions").value(0))
        .andExpect(jsonPath("$.totals.pointsSpent").value(0));
  }

  @Test
  void worksWithoutAnyParameter() throws Exception {
    mvc.perform(get("/admin/statistics").with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.days", hasSize(30)));
  }

  @Test
  void rejectsABadRangeAndBadValues() throws Exception {
    mvc.perform(
            get("/admin/statistics")
                .param("from", "2026-11-10")
                .param("to", "2026-11-09")
                .with(cityAdmin()))
        .andExpect(status().isBadRequest());
    mvc.perform(
            get("/admin/statistics")
                .param("from", "2025-01-01")
                .param("to", "2026-11-09")
                .with(cityAdmin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("to"));
    mvc.perform(get("/admin/statistics").param("from", "yesterday").with(cityAdmin()))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/admin/statistics").param("attractionId", "x").with(cityAdmin()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void anUnknownAttractionIsNotFound() throws Exception {
    mvc.perform(
            get("/admin/statistics")
                .param("attractionId", UUID.randomUUID().toString())
                .with(cityAdmin()))
        .andExpect(status().isNotFound());
  }

  @Test
  void aPartnerMayNotReadTheStatistics() throws Exception {
    mvc.perform(get("/admin/statistics").with(partner())).andExpect(status().isForbidden());
    mvc.perform(get("/admin/statistics/rewards").with(partner())).andExpect(status().isForbidden());
  }

  @Test
  void theRewardStatisticsAreForTravelerAdministrationOnly() throws Exception {
    mvc.perform(get("/admin/statistics/rewards").with(cityAdmin()))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/admin/statistics/rewards")
                .param("from", "2026-11-01")
                .param("to", "2026-11-30")
                .with(travelerAdmin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards", hasSize(0)))
        .andExpect(jsonPath("$.totals.redemptions").value(0));
    mvc.perform(get("/admin/statistics/rewards").param("from", "2024-01-01").with(travelerAdmin()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void noTokenIsUnauthorized() throws Exception {
    mvc.perform(get("/admin/statistics")).andExpect(status().isUnauthorized());
  }
}
