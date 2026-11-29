package ro.upb.traveler.tourist.auth;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.util.StringUtils;

/**
 * Everything except health, the OpenAPI description and the internal API (reachable only on the
 * private network) needs an access token of authentik's "Traveler app" provider, and an account
 * that started a session. No CORS: the mobile app is not a browser.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(TravelerSecurityProperties.class)
public class SecurityConfig {

  static final String DEFAULT_AUDIENCE = "traveler-app";

  private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http, CurrentUserResolver resolver, ProblemResponses problems) throws Exception {
    AuthenticationEntryPoint unauthorized = unauthorized(problems);
    AccessDeniedHandler forbidden =
        (request, response, ex) ->
            problems.write(
                response, HttpStatus.FORBIDDEN, "Your account may not use this endpoint.");
    http.csrf(AbstractHttpConfigurer::disable)
        .cors(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth ->
            auth.requestMatchers(
                    "/actuator/health",
                    "/actuator/health/**",
                    "/v3/api-docs",
                    "/v3/api-docs/**",
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/internal/**",
                    "/error")
                .permitAll()
                .anyRequest()
                .authenticated())
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(jwt ->
                    jwt.jwtAuthenticationConverter(token ->
                        new JwtAuthenticationToken(
                            token,
                            // Every account is a tourist.
                            AuthorityUtils.createAuthorityList("ROLE_TOURIST"),
                            token.getSubject())))
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler(forbidden))
        .exceptionHandling(exceptions ->
            exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
        .addFilterAfter(
            new AccountStatusFilter(resolver, problems), BearerTokenAuthenticationFilter.class);
    return http.build();
  }

  @Bean
  JwtDecoder jwtDecoder(TravelerSecurityProperties properties) {
    if (!StringUtils.hasText(properties.issuer()) || !StringUtils.hasText(properties.jwkSetUri())) {
      log.warn(
          "traveler.security.issuer or traveler.security.jwk-set-uri is not set:"
              + " every access token is rejected");
      return token -> {
        throw new BadJwtException("Access token validation is not configured");
      };
    }
    String audience =
        StringUtils.hasText(properties.audience()) ? properties.audience() : DEFAULT_AUDIENCE;
    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
            .jwsAlgorithms(algorithms ->
                algorithms.addAll(
                    List.of(
                        SignatureAlgorithm.RS256,
                        SignatureAlgorithm.RS384,
                        SignatureAlgorithm.RS512,
                        SignatureAlgorithm.ES256,
                        SignatureAlgorithm.ES384,
                        SignatureAlgorithm.ES512)))
            .build();
    decoder.setJwtValidator(tokenValidator(properties.issuer(), audience));
    return decoder;
  }

  /** Expiry, exact issuer and audience. */
  static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, String audience) {
    return new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(issuer),
        new JwtClaimValidator<List<String>>(
            JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)));
  }

  private static AuthenticationEntryPoint unauthorized(ProblemResponses problems) {
    BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    return (request, response, ex) -> {
      // Sets 401 and the WWW-Authenticate header.
      bearer.commence(request, response, ex);
      problems.write(response, HttpStatus.UNAUTHORIZED, "A valid access token is required.");
    };
  }
}
