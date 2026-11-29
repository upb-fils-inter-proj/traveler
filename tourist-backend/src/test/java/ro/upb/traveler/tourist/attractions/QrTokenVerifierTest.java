package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QrTokenVerifierTest {

  private final KeyPair pair = QrTokens.newKeyPair();
  private final QrTokenVerifier verifier = new QrTokenVerifier(pair.getPublic());
  private final UUID id = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");

  @Test
  void aTokenSignedLikeTheAdminBackendIsAccepted() {
    QrPayload payload = verifier.verify(QrTokens.sign(pair.getPrivate(), id, 3));
    assertThat(payload).isEqualTo(new QrPayload(id, 3));
  }

  @Test
  void thePublicKeyIsReadFromBase64OfX509Der() {
    String base64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    QrTokenVerifier parsed = new QrTokenVerifier(base64);
    assertThat(parsed.isConfigured()).isTrue();
    assertThat(parsed.verify(QrTokens.sign(pair.getPrivate(), id, 1)).attractionId()).isEqualTo(id);
  }

  @Test
  void anEmptyKeyMeansNotConfigured() {
    assertThat(new QrTokenVerifier("").isConfigured()).isFalse();
  }

  @Test
  void aBadKeyFailsAtStartup() {
    assertThatThrownBy(() -> new QrTokenVerifier("not a key"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aTokenSignedWithAnotherKeyIsRejected() {
    String token = QrTokens.sign(QrTokens.newKeyPair().getPrivate(), id, 1);
    assertInvalid(token);
  }

  @Test
  void aTamperedPayloadIsRejected() {
    String[] parts = QrTokens.sign(pair.getPrivate(), id, 1).split("\\.");
    String other = QrTokens.sign(pair.getPrivate(), id, 2).split("\\.")[1];
    assertInvalid(parts[0] + "." + other + "." + parts[2]);
  }

  @Test
  void aWrongPrefixIsRejected() {
    String token = QrTokens.sign(pair.getPrivate(), id, 1);
    assertInvalid("TRV2" + token.substring(4));
    assertInvalid(token.substring(5));
    assertInvalid(null);
    assertInvalid("");
  }

  @Test
  void badBase64IsRejected() {
    String[] parts = QrTokens.sign(pair.getPrivate(), id, 1).split("\\.");
    assertInvalid("TRV1.!!!." + parts[2]);
    assertInvalid(parts[0] + "." + parts[1] + ".@@@");
    assertInvalid(parts[0] + "." + parts[1] + "=." + parts[2]);
  }

  @Test
  void aWrongLengthIsRejected() {
    byte[] shortPayload = new byte[19];
    String signed = "TRV1." + Base64.getUrlEncoder().withoutPadding().encodeToString(shortPayload);
    assertInvalid(
        signed + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[64]));
    assertInvalid("TRV1.AAAA");
    assertInvalid("TRV1..");
    String token = QrTokens.sign(pair.getPrivate(), id, 1);
    assertInvalid(token + "AAAA");
    assertInvalid(token.substring(0, token.length() - 4));
  }

  private void assertInvalid(String token) {
    assertThatThrownBy(() -> verifier.verify(token)).isInstanceOf(InvalidQrException.class);
  }
}
