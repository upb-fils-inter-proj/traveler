package ro.upb.traveler.tourist.attractions;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Checks the token printed in an attraction's QR code, as the admin backend signs it: {@code
 * TRV1.<payload>.<signature>}. The payload is the base64url (no padding) of the 16 bytes of the
 * attraction id and the 4 big-endian bytes of the QR version; the signature is the base64url (no
 * padding) of the Ed25519 signature of the ASCII string {@code TRV1.<payload>}.
 *
 * <p>The public key is {@code traveler.qr.public-key}: X.509 SubjectPublicKeyInfo DER in base64.
 * This class only proves the token is genuine; whether the version is still current is decided
 * against the catalogue.
 */
@Component
class QrTokenVerifier {

  private static final Logger log = LoggerFactory.getLogger(QrTokenVerifier.class);

  private static final String PREFIX = "TRV1.";
  private static final int PAYLOAD_BYTES = 20;
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  private final PublicKey publicKey;

  @Autowired
  QrTokenVerifier(@Value("${traveler.qr.public-key:}") String publicKey) {
    this(parse(publicKey));
    if (this.publicKey == null) {
      log.warn("traveler.qr.public-key is not set: POST /claims answers 503");
    }
  }

  /** {@code publicKey} is null when no key is configured. */
  QrTokenVerifier(PublicKey publicKey) {
    this.publicKey = publicKey;
  }

  boolean isConfigured() {
    return publicKey != null;
  }

  /**
   * @throws InvalidQrException on any parsing or signature failure
   */
  QrPayload verify(String token) {
    if (publicKey == null) {
      throw new IllegalStateException("The QR public key is not configured");
    }
    if (token == null || !token.startsWith(PREFIX)) {
      throw new InvalidQrException("Wrong prefix");
    }
    int dot = token.lastIndexOf('.');
    if (dot < PREFIX.length()) {
      throw new InvalidQrException("Missing signature");
    }
    String signed = token.substring(0, dot);
    String encodedPayload = signed.substring(PREFIX.length());
    byte[] payload;
    byte[] signature;
    try {
      payload = DECODER.decode(encodedPayload);
      signature = DECODER.decode(token.substring(dot + 1));
    } catch (IllegalArgumentException e) {
      throw new InvalidQrException("Not base64url");
    }
    // Only the canonical encoding is accepted, so one payload has one spelling.
    if (payload.length != PAYLOAD_BYTES
        || !ENCODER.encodeToString(payload).equals(encodedPayload)) {
      throw new InvalidQrException("Wrong payload length");
    }
    if (!hasValidSignature(signed, signature)) {
      throw new InvalidQrException("Bad signature");
    }
    ByteBuffer buffer = ByteBuffer.wrap(payload);
    return new QrPayload(new UUID(buffer.getLong(), buffer.getLong()), buffer.getInt());
  }

  private boolean hasValidSignature(String signed, byte[] signature) {
    try {
      Signature verifier = Signature.getInstance("Ed25519");
      verifier.initVerify(publicKey);
      verifier.update(signed.getBytes(StandardCharsets.US_ASCII));
      return verifier.verify(signature);
    } catch (GeneralSecurityException e) {
      return false;
    }
  }

  static PublicKey parse(String base64) {
    if (!StringUtils.hasText(base64)) {
      return null;
    }
    try {
      return KeyFactory.getInstance("Ed25519")
          .generatePublic(new X509EncodedKeySpec(Base64.getMimeDecoder().decode(base64)));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      throw new IllegalStateException(
          "traveler.qr.public-key must be an Ed25519 public key, X.509 DER in base64", e);
    }
  }
}
