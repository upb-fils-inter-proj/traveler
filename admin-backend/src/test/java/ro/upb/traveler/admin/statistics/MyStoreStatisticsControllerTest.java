package ro.upb.traveler.admin.statistics;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.cityAdmin;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.partner;
import static ro.upb.traveler.admin.testsupport.AdminTestBeans.travelerAdmin;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import ro.upb.traveler.admin.partner.Partner;
import ro.upb.traveler.admin.security.SecurityConfig;
import ro.upb.traveler.admin.testsupport.AdminTestBeans;
import ro.upb.traveler.admin.testsupport.InMemoryRewardStore;
import ro.upb.traveler.admin.testsupport.InMemoryStaffRepository;
import ro.upb.traveler.admin.testsupport.InMemoryStatisticsRepository;

/** GET /admin/my-store/statistics: roles, parameters and the JSON of S5_API.md. */
@WebMvcTest(controllers = MyStoreStatisticsController.class)
@Import({SecurityConfig.class, StoreStatisticsService.class, AdminTestBeans.class})
class MyStoreStatisticsControllerTest {

  private static final String PATH = "/admin/my-store/statistics";

  @Autowired private MockMvc mvc;
  @Autowired private InMemoryRewardStore store;
  @Autowired private InMemoryStatisticsRepository rows;

  private Partner mine;
  private Partner other;
  private final UUID coffee = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    store.reset();
    rows.reset();
    mine = store.addPartner(InMemoryStaffRepository.PARTNER.id(), "Cafe Mine");
    other = store.addPartner(UUID.randomUUID(), "Cafe Other");
  }

  @Test
  void aPartnerSeesItsOwnStatisticsOnly() throws Exception {
    rows.add(coffee, "Coffee", mine.id(), LocalDate.parse("2026-12-10"), 3, 450);
    rows.add(coffee, "Coffee", other.id(), LocalDate.parse("2026-12-10"), 99, 14850);

    mvc.perform(get(PATH).param("from", "2026-12-09").param("to", "2026-12-11").with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.from").value("2026-12-09"))
        .andExpect(jsonPath("$.to").value("2026-12-11"))
        .andExpect(jsonPath("$.rewards", hasSize(1)))
        .andExpect(jsonPath("$.rewards[0].rewardId").value(coffee.toString()))
        .andExpect(jsonPath("$.rewards[0].title").value("Coffee"))
        .andExpect(jsonPath("$.rewards[0].redemptions").value(3))
        .andExpect(jsonPath("$.rewards[0].pointsSpent").value(450))
        .andExpect(jsonPath("$.days", hasSize(3)))
        .andExpect(jsonPath("$.days[0].day").value("2026-12-09"))
        .andExpect(jsonPath("$.days[0].redemptions").value(0))
        .andExpect(jsonPath("$.days[1].day").value("2026-12-10"))
        .andExpect(jsonPath("$.days[1].redemptions").value(3));
  }

  @Test
  void withoutParametersItIsTheLast30Days() throws Exception {
    mvc.perform(get(PATH).with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.to").value("2026-12-20"))
        .andExpect(jsonPath("$.from").value("2026-11-21"))
        .andExpect(jsonPath("$.days", hasSize(30)));
  }

  @Test
  void aStoreIdInTheRequestIsIgnored() throws Exception {
    rows.add(coffee, "Coffee", mine.id(), LocalDate.parse("2026-12-10"), 3, 450);
    rows.add(coffee, "Coffee", other.id(), LocalDate.parse("2026-12-10"), 99, 14850);

    mvc.perform(
            get(PATH)
                .param("from", "2026-12-10")
                .param("to", "2026-12-10")
                .param("partnerId", other.id().toString())
                .param("storeId", other.id().toString())
                .with(partner()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rewards[0].redemptions").value(3));
  }

  @Test
  void onlyPartnersMayReadIt() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    for (RequestPostProcessor who : List.of(cityAdmin(), travelerAdmin())) {
      mvc.perform(get(PATH).with(who)).andExpect(status().isForbidden());
    }
  }

  @Test
  void badDatesAndRangesAre400() throws Exception {
    mvc.perform(get(PATH).param("from", "10-12-2026").with(partner()))
        .andExpect(status().isBadRequest());
    mvc.perform(get(PATH).param("to", "tomorrow").with(partner()))
        .andExpect(status().isBadRequest());
    mvc.perform(get(PATH).param("from", "2026-12-10").param("to", "2026-12-09").with(partner()))
        .andExpect(status().isBadRequest());
    mvc.perform(get(PATH).param("from", "2025-01-01").param("to", "2026-12-09").with(partner()))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aPartnerWithoutAStoreIs404NoStore() throws Exception {
    store.reset();

    mvc.perform(get(PATH).with(partner()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NO_STORE"));
  }
}
