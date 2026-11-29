package ro.upb.traveler.tourist;

import java.time.Clock;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The clock and the scheduled jobs of the whole backend (outbox sender, location clean-up, health
 * monitor and the later jobs). ShedLock (table {@code shedlock}) makes sure only one backend
 * instance runs a job. Tests switch the scheduler off with {@code
 * traveler.scheduling.enabled=false} and call the job methods directly.
 */
@Configuration
public class SchedulingConfig {

  @Bean
  @ConditionalOnMissingBean
  Clock clock() {
    return Clock.systemUTC();
  }

  /** The lock provider of the jobs, on the {@code shedlock} table with the database time. */
  public static LockProvider jdbcLockProvider(DataSource dataSource) {
    return new JdbcTemplateLockProvider(
        JdbcTemplateLockProvider.Configuration.builder()
            .withJdbcTemplate(new JdbcTemplate(dataSource))
            .usingDbTime()
            .build());
  }

  @Configuration
  @EnableScheduling
  @EnableSchedulerLock(defaultLockAtMostFor = "PT30M")
  @ConditionalOnProperty(name = "traveler.scheduling.enabled", matchIfMissing = true)
  static class Scheduling {

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
      return jdbcLockProvider(dataSource);
    }
  }
}
