package ro.upb.traveler.tourist.location;

import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.auth.CurrentUser;

@RestController
public class LocationController {

  private final LocationService locations;

  LocationController(LocationService locations) {
    this.locations = locations;
  }

  /** The app sends the current position, at most one fix every 5 seconds. */
  @PostMapping("/me/location")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void report(CurrentUser user, @Valid @RequestBody LocationDto fix) {
    locations.reportLocation(user.id(), fix);
  }

  @ExceptionHandler(InvalidLocationException.class)
  ProblemDetail invalid(InvalidLocationException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail invalid(MethodArgumentNotValidException e) {
    String detail =
        e.getBindingResult().getFieldErrors().stream()
            .map(error -> error.getField() + " " + error.getDefaultMessage())
            .sorted()
            .reduce((a, b) -> a + "; " + b)
            .orElse("Invalid location.");
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail unreadable(HttpMessageNotReadableException e) {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.BAD_REQUEST,
        "The body must be JSON with lat, lon, accuracyM and an optional ISO-8601 recordedAt.");
  }

  @ExceptionHandler(TooManyLocationsException.class)
  ResponseEntity<ProblemDetail> tooMany(TooManyLocationsException e) {
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, "1")
        .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage()));
  }
}
