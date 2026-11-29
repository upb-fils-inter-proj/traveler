package ro.upb.traveler.tourist.push;

/**
 * Sends one push notification to one device. The implementation is chosen with {@code
 * traveler.push.provider} (see {@link PushConfig}): {@code log} on the test environment, {@code
 * fcm} (Firebase Cloud Messaging, HTTP v1, which also reaches iOS through APNs) when credentials
 * exist.
 */
public interface PushSender {

  /**
   * @throws PushException when the push could not be sent; callers log it and go on, a push never
   *     fails the operation that caused it
   */
  void send(PushMessage message) throws PushException;
}
