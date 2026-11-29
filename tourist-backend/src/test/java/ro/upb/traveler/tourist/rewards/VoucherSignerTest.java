package ro.upb.traveler.tourist.rewards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VoucherSignerTest {

  private final KeyPair keys = RewardFixtures.newKeyPair();
  private final VoucherSigner signer = new VoucherSigner(keys.getPrivate());
  private final UUID voucher = UUID.randomUUID();
  private final UUID partner = UUID.randomUUID();
  private final Instant expires = Instant.parse("2027-01-10T12:00:00Z");

  @Test
  void theTokenHasTheDocumentedShapeAndAValidSignature() throws Exception {
    String token = signer.token(voucher, partner, expires);

    String[] parts = token.split("\\.");
    assertThat(parts).hasSize(3);
    assertThat(parts[0] + ".").isEqualTo(VoucherSigner.PREFIX);
    assertThat(token).matches("[A-Za-z0-9._-]+");
    byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
    ByteBuffer buffer = ByteBuffer.wrap(payload);
    assertThat(new UUID(buffer.getLong(), buffer.getLong())).isEqualTo(voucher);
    assertThat(new UUID(buffer.getLong(), buffer.getLong())).isEqualTo(partner);
    assertThat(buffer.getLong()).isEqualTo(expires.getEpochSecond());

    Signature verifier = Signature.getInstance("Ed25519");
    verifier.initVerify(keys.getPublic());
    verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    // 64 signature bytes: far more than the 128 bits an unguessable token needs.
    assertThat(Base64.getUrlDecoder().decode(parts[2])).hasSize(64);
  }

  @Test
  void theSameVoucherAlwaysGivesTheSameToken() {
    assertThat(signer.token(voucher, partner, expires))
        .isEqualTo(signer.token(voucher, partner, expires));
  }

  @Test
  void aSubSecondExpiryDoesNotChangeTheToken() {
    assertThat(signer.token(voucher, partner, expires.plusMillis(900)))
        .isEqualTo(signer.token(voucher, partner, expires));
  }

  @Test
  void anotherVoucherGivesAnotherToken() {
    String first = signer.token(voucher, partner, expires);

    assertThat(signer.token(UUID.randomUUID(), partner, expires)).isNotEqualTo(first);
    assertThat(signer.token(voucher, UUID.randomUUID(), expires)).isNotEqualTo(first);
    assertThat(signer.token(voucher, partner, expires.plusSeconds(1))).isNotEqualTo(first);
  }

  @Test
  void anotherKeyGivesAnotherSignature() {
    VoucherSigner other = new VoucherSigner(RewardFixtures.newKeyPair().getPrivate());

    assertThat(other.token(voucher, partner, expires))
        .isNotEqualTo(signer.token(voucher, partner, expires));
  }

  @Test
  void theHashIsSha256OfTheToken() {
    String token = signer.token(voucher, partner, expires);

    byte[] hash = VoucherSigner.hash(token);

    assertThat(hash).hasSize(32);
    assertThat(hash).isEqualTo(VoucherSigner.hash(token));
    assertThat(hash).isNotEqualTo(VoucherSigner.hash(token + "x"));
  }

  @Test
  void withoutAKeyTheSignerIsNotConfigured() {
    VoucherSigner none = new VoucherSigner("");

    assertThat(none.isConfigured()).isFalse();
    assertThatThrownBy(() -> none.token(voucher, partner, expires))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aKeyInPkcs8Base64IsAccepted() {
    String base64 = Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());

    VoucherSigner fromConfig = new VoucherSigner(base64);

    assertThat(fromConfig.isConfigured()).isTrue();
    assertThat(fromConfig.token(voucher, partner, expires))
        .isEqualTo(signer.token(voucher, partner, expires));
  }

  @Test
  void aKeyThatIsNotAnEd25519KeyFailsAtStartup() {
    assertThatThrownBy(() -> new VoucherSigner("bm90IGEga2V5"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("traveler.voucher.signing-key");
  }
}
