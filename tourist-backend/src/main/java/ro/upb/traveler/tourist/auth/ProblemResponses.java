package ro.upb.traveler.tourist.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

/** Writes errors that happen before a controller runs as ProblemDetail (RFC 9457). */
@Component
class ProblemResponses {

  private final ObjectMapper objectMapper;

  ProblemResponses(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  void write(HttpServletResponse response, HttpStatus status, String detail) throws IOException {
    write(response, status, detail, null);
  }

  /** With a machine-readable {@code code} property, which the mobile app reads. */
  void write(HttpServletResponse response, HttpStatus status, String detail, String code)
      throws IOException {
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    if (code != null) {
      problem.setProperty("code", code);
    }
    objectMapper.writeValue(response.getOutputStream(), problem);
  }
}
