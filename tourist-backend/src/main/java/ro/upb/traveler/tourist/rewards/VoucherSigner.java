package ro.upb.traveler.tourist.rewards;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Makes the token printed in the QR code of a voucher: {@code TRVV1.<payload>.<signature>}. The
 * payload is the base64url (no padding) of the 16 bytes of the voucher id, the 16 bytes of the
 * partner id and the 8 big-endian bytes of the expiry in epoch seconds; the signature is the
 * base64url (no padding) of the Ed25519 signature of the ASCII string {@code TRVV1.<payload>}.
 *
 * <p>Why a signed token and not a random one: the voucher list must show the QR code again at any
 * time, but the database only keeps the SHA-256 hash of the token ({@code vouchers.token_hash}), so
 * a stolen copy of the database yields no usable voucher. Ed25519 is deterministic, so the same
 * voucher always gives the same token and the list can compute it again instead of storing it. A
 * signature is 512 bits that nobody can guess or forge without the private key, and the partner
 * scan accepts a token only when its hash is in the database, so even a leaked key forges nothing.
 * The payload lets the admin backend refuse a voucher of another store without a call (spec
 * 6.1.8.1.1, {@code WRONG_STORE}); it holds no user data.
 *
 * <p>The key is {@code traveler.voucher.signing-key}: an Ed25519 private key, PKCS#8 DER in base64.
 * The partner scan is checked here, by the tourist backend ({@link #verify}): the admin backend
 * only forwards the token, so it needs no key.
 */
@Component
class VoucherSigner {

  private static final Logger log = LoggerFactory.getLogger(VoucherSigner.class);

  static final String PREFIX = "TRVV1.";

  private static final int PAYLOAD_LENGTH = 40;
  private static final int MAX_TOKEN_LENGTH = 256;
  // Year 9999: far beyond any voucher, and safe for Instant and for timestamptz.
  private static final long MAX_EPOCH_SECOND = 253_402_300_799L;

  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final PrivateKey privateKey;

  @Autowired
  VoucherSigner(@Value("${traveler.voucher.signing-key:}") String privateKey) {
    this(parse(privateKey));
    if (this.privateKey == null) {
      log.warn("traveler.voucher.signing-key is not set: POST /vouchers answers 503");
    }
  }

  /** {@code privateKey} is null when no key is configured. */
  VoucherSigner(PrivateKey privateKey) {
    this.privateKey = privateKey;
  }

  boolean isConfigured() {
    return privateKey != null;
  }

  /** The token of the voucher; {@code expiresAt} is used in whole seconds. */
  String token(UUID voucherId, UUID partnerId, Instant expiresAt) {
    if (privateKey == null) {
      throw new IllegalStateException("The voucher signing key is not configured");
    }
    ByteBuffer payload = ByteBuffer.allocate(PAYLOAD_LENGTH);
    payload
        .putLong(voucherId.getMostSignificantBits())
        .putLong(voucherId.getLeastSignificantBits())
        .putLong(partnerId.getMostSignificantBits())
        .putLong(partnerId.getLeastSignificantBits())
        .putLong(expiresAt.getEpochSecond());
    String signed = PREFIX + ENCODER.encodeToString(payload.array());
    try {
      Signature signer = Signature.getInstance("Ed25519");
      signer.initSign(privateKey);
      signer.update(signed.getBytes(StandardCharsets.US_ASCII));
      return signed + "." + ENCODER.encodeToString(signer.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("The voucher token could not be signed", e);
    }
  }

  /** What a verified token says; {@code expiresAt} is in whole seconds. */
  record Scanned(UUID voucherId, UUID partnerId, Instant expiresAt) {}

  /**
   * Checks a scanned token: the shape, the Ed25519 signature and the payload. Ed25519 is
   * deterministic, so the token is made again from its own payload with the private key and must be
   * identical (compared in constant time); that also refuses a signature or a payload that is
   * encoded in another way. Empty for anything that is not a token of ours. The token is never
   * logged.
   *
   * @throws IllegalStateException when no signing key is configured
   */
  Optional<Scanned> verify(String token) {
    if (privateKey == null) {
      throw new IllegalStateException("The voucher signing key is not configured");
    }
    if (token == null || !token.startsWith(PREFIX) || token.length() > MAX_TOKEN_LENGTH) {
      return Optional.empty();
    }
    String[] parts = token.split("\\.", -1);
    if (parts.length != 3) {
      return Optional.empty();
    }
    byte[] payload;
    try {
      payload = Base64.getUrlDecoder().decode(parts[1]);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
    if (payload.length != PAYLOAD_LENGTH) {
      return Optional.empty();
    }
    ByteBuffer buffer = ByteBuffer.wrap(payload);
    UUID voucherId = new UUID(buffer.getLong(), buffer.getLong());
    UUID partnerId = new UUID(buffer.getLong(), buffer.getLong());
    long expiry = buffer.getLong();
    if (expiry < 0 || expiry > MAX_EPOCH_SECOND) {
      return Optional.empty();
    }
    Instant expiresAt = Instant.ofEpochSecond(expiry);
    String expected = token(voucherId, partnerId, expiresAt);
    boolean valid =
        MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.US_ASCII),
            token.getBytes(StandardCharsets.US_ASCII));
    return valid ? Optional.of(new Scanned(voucherId, partnerId, expiresAt)) : Optional.empty();
  }

  /** SHA-256 of the token as UTF-8: what {@code vouchers.token_hash} holds. */
  static byte[] hash(String token) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static PrivateKey parse(String base64) {
    if (!StringUtils.hasText(base64)) {
      return null;
    }
    try {
      return KeyFactory.getInstance("Ed25519")
          .generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(base64)));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      throw new IllegalStateException(
          "traveler.voucher.signing-key must be an Ed25519 private key, PKCS#8 DER in base64", e);
    }
  }
}
