package ro.upb.traveler.admin.statistics;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class StatisticsConfig {

  @Bean
  Clock statisticsClock() {
    return Clock.systemUTC();
  }
}
