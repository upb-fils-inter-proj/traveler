package ro.upb.traveler.admin.testsupport;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import ro.upb.traveler.admin.security.InternalJwtDecoder;
import ro.upb.traveler.admin.security.SecurityConfig;

/**
 * The test token helper for /internal/**: the tokens the tourist backend would send (issuer and
 * audience of authentik's "traveler-tourist-backend" client).
 *
 * <p>{@link #touristBackend()} marks a MockMvc request as sent by the tourist backend; the token is
 * not decoded, so it needs no key. For tests of the token check itself, an instance signs real
 * tokens with a generated RSA key and {@link #decoder()} validates them like the application does.
 */
public final class ServiceTokens {

  public static final String ISSUER = "https://auth.test/application/o/traveler-tourist-backend/";
  public static final String AUDIENCE = "traveler-tourist-backend";

  private final RSAPrivateKey privateKey;
  private final RSAPublicKey publicKey;

  public ServiceTokens() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      KeyPair pair = generator.generateKeyPair();
      privateKey = (RSAPrivateKey) pair.getPrivate();
      publicKey = (RSAPublicKey) pair.getPublic();
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A request of the tourist backend, for tests that do not look at the token check. */
  public static JwtRequestPostProcessor touristBackend() {
    return jwt().jwt(j -> j.issuer(ISSUER).audience(List.of(AUDIENCE)).subject("service-account"));
  }

  public InternalJwtDecoder decoder() {
    return new InternalJwtDecoder(decoder(ISSUER, AUDIENCE));
  }

  /**
   * A decoder with the key of this instance and the production rules for this issuer and audience.
   */
  public JwtDecoder decoder(String issuer, String audience) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
    decoder.setJwtValidator(SecurityConfig.tokenValidator(issuer, audience));
    return decoder;
  }

  /** A valid service token. */
  public String token() {
    return token(ISSUER, List.of(AUDIENCE), "service-account", Instant.now().plusSeconds(300));
  }

  /** The value of an Authorization header with a valid service token. */
  public String bearer() {
    return "Bearer " + token();
  }

  public String token(String issuer, List<String> audience, String subject, Instant expiresAt) {
    try {
      JWTClaimsSet claims =
          new JWTClaimsSet.Builder()
              .issuer(issuer)
              .audience(audience)
              .subject(subject)
              .issueTime(Date.from(expiresAt.minusSeconds(600)))
              .expirationTime(Date.from(expiresAt))
              .build();
      SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
      jwt.sign(new RSASSASigner(privateKey));
      return jwt.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }
}
