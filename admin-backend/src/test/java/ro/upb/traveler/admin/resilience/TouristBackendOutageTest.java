package ro.upb.traveler.admin.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.admin.touristclient.api.VouchersApi;
import ro.upb.traveler.admin.touristclient.model.RedeemRequest;

/**
 * A call to the tourist backend while it is down: a hanging or refusing server fails the first
 * calls (502), the breaker opens, and from then on the answer is 502 at once, without a connection.
 * The test controller stands for the voucher scan, which calls the same generated client.
 */
@WebMvcTest(TouristBackendOutageTest.ScanController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({ResilienceExceptionHandler.class, TouristBackendOutageTest.ScanController.class})
class TouristBackendOutageTest {

  @RestController
  static class ScanController {
    static VouchersApi vouchers;

    @PostMapping("/test/scan")
    void scan() {
      vouchers.redeemVoucher(
          new RedeemRequest().qrToken("token").partnerId(UUID.randomUUID()), null);
    }
  }

  @Autowired private MockMvc mvc;
  private TouristOutage outage;

  @AfterEach
  void stop() {
    if (outage != null) {
      outage.close();
    }
  }

  private void use(TouristOutage down) {
    outage = down;
    ScanController.vouchers = new VouchersApi(down.client());
  }

  private Duration scan() throws Exception {
    long start = System.nanoTime();
    mvc.perform(post("/test/scan"))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("UPSTREAM_UNAVAILABLE"));
    return Duration.ofNanos(System.nanoTime() - start);
  }

  @Test
  void aHangingTouristBackendIsAnswered502ThenTheBreakerOpensAndTheAnswerIsImmediate()
      throws Exception {
    use(TouristOutage.hanging());

    for (int i = 0; i < 3; i++) {
      assertThat(scan()).isLessThan(Duration.ofSeconds(3));
    }
    assertThat(outage.breakerIsOpen()).isTrue();
    int reached = outage.requests();

    assertThat(scan()).isLessThan(Duration.ofMillis(200));
    assertThat(outage.requests()).isEqualTo(reached);
  }

  @Test
  void aRefusingTouristBackendIsAnswered502AndTheBreakerOpens() throws Exception {
    use(TouristOutage.refusing());

    for (int i = 0; i < 5; i++) {
      scan();
    }

    assertThat(outage.breakerIsOpen()).isTrue();
  }
}
