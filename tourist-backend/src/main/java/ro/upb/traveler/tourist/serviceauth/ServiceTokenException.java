package ro.upb.traveler.tourist.serviceauth;

/** The token endpoint did not give a token (down, slow, refused or answered nonsense). */
public class ServiceTokenException extends RuntimeException {

  public ServiceTokenException(String message) {
    super(message);
  }

  public ServiceTokenException(String message, Throwable cause) {
    super(message, cause);
  }
}
