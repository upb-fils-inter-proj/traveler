package ro.upb.traveler.admin.authentik;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The authentik user is not a Traveler staff user, so staff management must not touch it. Answered
 * as a 409 problem with a machine-readable {@code code}.
 */
public class NotStaffAccountException extends ErrorResponseException {

  /** A superuser (such as akadmin) or a service account. */
  public static final String PROTECTED_ACCOUNT = "PROTECTED_ACCOUNT";

  /** A user outside the staff path of authentik (for example a tourist or another admin). */
  public static final String NOT_A_STAFF_ACCOUNT = "NOT_A_STAFF_ACCOUNT";

  private NotStaffAccountException(String code, String detail) {
    super(HttpStatus.CONFLICT, problem(code, detail), null);
  }

  static NotStaffAccountException protectedAccount() {
    return new NotStaffAccountException(
        PROTECTED_ACCOUNT,
        "This account belongs to the identity provider and cannot be changed here.");
  }

  static NotStaffAccountException notStaff() {
    return new NotStaffAccountException(
        NOT_A_STAFF_ACCOUNT,
        "This account is not a Traveler staff account and cannot be changed here.");
  }

  private static ProblemDetail problem(String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, detail);
    problem.setProperty("code", code);
    return problem;
  }
}
