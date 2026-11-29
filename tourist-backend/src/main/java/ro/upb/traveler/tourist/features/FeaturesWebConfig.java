package ro.upb.traveler.tourist.features;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Puts the guard of {@link RequiresFeature} in front of the endpoints. The flags are optional here
 * only so that tests of a single controller (which do not load the flag service) keep working; the
 * application always has them.
 */
@Configuration
public class FeaturesWebConfig implements WebMvcConfigurer {

  private final ObjectProvider<FeatureFlagService> flags;
  private final ObjectProvider<ObjectMapper> objectMapper;

  FeaturesWebConfig(
      ObjectProvider<FeatureFlagService> flags, ObjectProvider<ObjectMapper> objectMapper) {
    this.flags = flags;
    this.objectMapper = objectMapper;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    FeatureFlagService service = flags.getIfAvailable();
    if (service != null) {
      registry.addInterceptor(new FeatureGuardInterceptor(service, objectMapper.getObject()));
    }
  }
}
