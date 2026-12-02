package ro.upb.traveler.tourist.features;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Answers 503 {@code FEATURE_UNAVAILABLE} on an endpoint marked with {@link RequiresFeature} while
 * its feature is off. Reads the flags from memory, so it adds no database call to a request.
 */
class FeatureGuardInterceptor implements HandlerInterceptor {

  static final String CODE = Feature.UNAVAILABLE_CODE;

  private final FeatureFlagService flags;
  private final ObjectMapper objectMapper;

  FeatureGuardInterceptor(FeatureFlagService flags, ObjectMapper objectMapper) {
    this.flags = flags;
    this.objectMapper = objectMapper;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws IOException {
    if (!(handler instanceof HandlerMethod method)) {
      return true;
    }
    RequiresFeature required =
        AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), RequiresFeature.class);
    if (required == null) {
      required =
          AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), RequiresFeature.class);
    }
    if (required == null || flags.isEnabled(required.value())) {
      return true;
    }
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE,
            "This feature is temporarily unavailable. Try again later.");
    problem.setProperty("code", CODE);
    problem.setProperty("feature", required.value().key());
    response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    response.setHeader("Retry-After", "10");
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
    return false;
  }
}
