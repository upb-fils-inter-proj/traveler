package ro.upb.traveler.admin.serviceauth;

import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the service token fresh in the background: it gets one at start-up and renews it when 75%
 * of its lifetime has passed. A request (for example a voucher scan, which must finish within 2
 * seconds) then normally finds a valid token and does not wait for the token endpoint. When the
 * token endpoint is down, start-up is not affected and the renewer retries every 10 seconds.
 */
public class ServiceTokenRenewer {

  private static final Logger log = LoggerFactory.getLogger(ServiceTokenRenewer.class);

  private final ServiceTokenProvider tokens;
  private final ScheduledExecutorService scheduler;
  private volatile boolean stopped;

  public ServiceTokenRenewer(ServiceTokenProvider tokens, ScheduledExecutorService scheduler) {
    this.tokens = tokens;
    this.scheduler = scheduler;
  }

  /** Schedules the first renewal at once. Does nothing while the client is not configured. */
  public void start() {
    if (!tokens.isConfigured()) {
      log.debug("Service client not configured, the token is not renewed in the background");
      return;
    }
    schedule(Duration.ZERO);
  }

  public void stop() {
    stopped = true;
    scheduler.shutdownNow();
  }

  private void schedule(Duration delay) {
    if (stopped) {
      return;
    }
    scheduler.schedule(this::run, delay.toMillis(), TimeUnit.MILLISECONDS);
  }

  private void run() {
    Duration next = Duration.ofSeconds(10);
    try {
      next = tokens.refreshAhead();
    } catch (RuntimeException e) {
      log.warn("Token renewal failed: {}", e.getMessage());
    }
    schedule(next);
  }
}
