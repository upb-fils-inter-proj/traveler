package ro.upb.traveler.admin.authentik;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The authentik user is protected or Traveler staff, so the deletion of a tourist's identity must
 * not touch it. Answered as a 409 problem with a machine-readable {@code code}.
 */
public class NotATouristException extends ErrorResponseException {

  /** A superuser (such as akadmin) or a service account. */
  public static final String PROTECTED_ACCOUNT = "PROTECTED_ACCOUNT";

  /** A user in the staff path or in a Traveler staff group. */
  public static final String STAFF_ACCOUNT = "STAFF_ACCOUNT";

  private NotATouristException(String code, String detail) {
    super(HttpStatus.CONFLICT, problem(code, detail), null);
  }

  static NotATouristException protectedAccount() {
    return new NotATouristException(
        PROTECTED_ACCOUNT, "This account belongs to the identity provider and is not deleted.");
  }

  static NotATouristException staff() {
    return new NotATouristException(
        STAFF_ACCOUNT, "This account is a Traveler staff account and is not deleted here.");
  }

  private static ProblemDetail problem(String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
    problem.setProperty("code", code);
    return problem;
  }
}
