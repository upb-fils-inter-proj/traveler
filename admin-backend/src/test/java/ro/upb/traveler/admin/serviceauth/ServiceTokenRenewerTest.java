package ro.upb.traveler.admin.serviceauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ServiceTokenRenewerTest {

  private static final String TOKEN_URI = "http://authentik/application/o/token/";

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));

  /** Remembers what was scheduled; the test runs it by hand. */
  private static final class ManualScheduler {
    final List<Runnable> tasks = new ArrayList<>();
    final List<Long> delaysMillis = new ArrayList<>();
    boolean shutDown;

    ScheduledExecutorService proxy() {
      return (ScheduledExecutorService)
          java.lang.reflect.Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {ScheduledExecutorService.class},
              (proxy, method, args) -> {
                if (method.getName().equals("schedule") && args[0] instanceof Runnable task) {
                  tasks.add(task);
                  delaysMillis.add((Long) args[1]);
                  return new NoFuture();
                }
                if (method.getName().equals("shutdownNow")) {
                  shutDown = true;
                  return List.of();
                }
                throw new UnsupportedOperationException(method.getName());
              });
    }

    void runNext() {
      tasks.remove(0).run();
    }
  }

  private static final class NoFuture implements ScheduledFuture<Object> {
    public long getDelay(TimeUnit unit) {
      return 0;
    }

    public int compareTo(Delayed o) {
      return 0;
    }

    public boolean cancel(boolean b) {
      return false;
    }

    public boolean isCancelled() {
      return false;
    }

    public boolean isDone() {
      return false;
    }

    public Object get() {
      return null;
    }

    public Object get(long t, TimeUnit u) {
      return null;
    }
  }

  private ServiceTokenProvider provider(
      ServiceClientProperties props, MockRestServiceServer[] out) {
    RestClient.Builder builder = RestClient.builder();
    out[0] = MockRestServiceServer.bindTo(builder).build();
    return new ServiceTokenProvider(props, builder.build(), clock);
  }

  private static final ServiceClientProperties CONFIGURED =
      new ServiceClientProperties(TOKEN_URI, "id", "secret");

  @Test
  void fetchesAtStartUpAndSchedulesTheNextRenewalAtThreeQuarters() {
    MockRestServiceServer[] authentik = new MockRestServiceServer[1];
    ServiceTokenProvider tokens = provider(CONFIGURED, authentik);
    authentik[0]
        .expect(once(), requestTo(TOKEN_URI))
        .andRespond(
            withSuccess(
                "{\"access_token\":\"t1\",\"expires_in\":300}", MediaType.APPLICATION_JSON));
    ManualScheduler scheduler = new ManualScheduler();
    ServiceTokenRenewer renewer = new ServiceTokenRenewer(tokens, scheduler.proxy());

    renewer.start();
    assertThat(scheduler.delaysMillis).containsExactly(0L);
    scheduler.runNext();

    assertThat(scheduler.delaysMillis).containsExactly(0L, Duration.ofSeconds(225).toMillis());
    authentik[0].verify();
  }

  @Test
  void aDownTokenEndpointDoesNotBreakStartUpAndIsRetried() {
    MockRestServiceServer[] authentik = new MockRestServiceServer[1];
    ServiceTokenProvider tokens = provider(CONFIGURED, authentik);
    authentik[0].expect(once(), requestTo(TOKEN_URI)).andRespond(withServerError());
    ManualScheduler scheduler = new ManualScheduler();
    ServiceTokenRenewer renewer = new ServiceTokenRenewer(tokens, scheduler.proxy());

    renewer.start();
    scheduler.runNext();

    assertThat(scheduler.delaysMillis).containsExactly(0L, 10_000L);
  }

  @Test
  void doesNothingWithoutAClientSecret() {
    MockRestServiceServer[] authentik = new MockRestServiceServer[1];
    ServiceTokenProvider tokens =
        provider(new ServiceClientProperties(TOKEN_URI, "id", ""), authentik);
    ManualScheduler scheduler = new ManualScheduler();

    new ServiceTokenRenewer(tokens, scheduler.proxy()).start();

    assertThat(scheduler.tasks).isEmpty();
  }

  @Test
  void stopsSchedulingAfterStop() {
    MockRestServiceServer[] authentik = new MockRestServiceServer[1];
    ServiceTokenProvider tokens = provider(CONFIGURED, authentik);
    authentik[0].expect(once(), requestTo(TOKEN_URI)).andRespond(withServerError());
    ManualScheduler scheduler = new ManualScheduler();
    ServiceTokenRenewer renewer = new ServiceTokenRenewer(tokens, scheduler.proxy());

    renewer.start();
    renewer.stop();
    scheduler.runNext();

    assertThat(scheduler.shutDown).isTrue();
    assertThat(scheduler.tasks).isEmpty();
  }
}
