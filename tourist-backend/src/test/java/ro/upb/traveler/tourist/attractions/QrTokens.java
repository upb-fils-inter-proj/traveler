package ro.upb.traveler.tourist.attractions;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.UUID;

/**
 * Test helper that signs QR tokens exactly like the admin backend's {@code QrTokens.sign} (copied
 * from there), so the verifier is tested against the real format.
 */
final class QrTokens {

  private static final String PREFIX = "TRV1.";
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private QrTokens() {}

  static KeyPair newKeyPair() {
    try {
      return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  static String sign(PrivateKey key, UUID attractionId, int qrVersion) {
    byte[] payload =
        ByteBuffer.allocate(20)
            .putLong(attractionId.getMostSignificantBits())
            .putLong(attractionId.getLeastSignificantBits())
            .putInt(qrVersion)
            .array();
    String signed = PREFIX + ENCODER.encodeToString(payload);
    try {
      Signature signature = Signature.getInstance("Ed25519");
      signature.initSign(key);
      signature.update(signed.getBytes(StandardCharsets.US_ASCII));
      return signed + "." + ENCODER.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
