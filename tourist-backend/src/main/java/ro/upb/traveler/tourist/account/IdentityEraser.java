package ro.upb.traveler.tourist.account;

/**
 * Deletes the sign-in identity of an erased tourist at authentik (name, email, login). The tourist
 * backend has no authentik token, so this goes through the admin backend.
 */
interface IdentityEraser {

  /** What the identity provider did with a subject. */
  enum Result {
    /** The identity is deleted, or did not exist (any more). */
    DELETED,
    /** The subject can never be deleted (staff, protected, or not a uuid): do not retry. */
    REFUSED
  }

  /**
   * @throws RuntimeException when the admin backend or authentik did not answer: the caller keeps
   *     the subject and tries again later
   */
  Result delete(String subject);
}
