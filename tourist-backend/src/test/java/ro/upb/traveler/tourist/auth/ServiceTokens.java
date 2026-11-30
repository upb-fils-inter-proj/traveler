package ro.upb.traveler.tourist.auth;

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
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * The test token helper for /internal/**: signs the tokens the admin backend would send (issuer and
 * audience of authentik's "traveler-admin-backend" client) with a generated RSA key, and gives a
 * decoder that validates them like the application does. Use {@link #decoder()} as the
 * InternalJwtDecoder bean of a test and {@link #bearer()} as the Authorization header.
 */
public final class ServiceTokens {

  public static final String ISSUER = "https://auth.test/application/o/traveler-admin-backend/";
  public static final String AUDIENCE = "traveler-admin-backend";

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

  public InternalJwtDecoder decoder() {
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
    decoder.setJwtValidator(SecurityConfig.tokenValidator(ISSUER, AUDIENCE));
    return new InternalJwtDecoder(decoder);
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
