package ro.upb.traveler.tourist.auth;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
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
 * Two filter chains. /internal/** (reachable only on the private network) needs a service token of
 * the admin backend: authentik's "traveler-admin-backend" client, checked by its own decoder.
 * Everything else except health and the OpenAPI description needs an access token of authentik's
 * "Traveler app" provider, and an account that started a session. The two kinds of token have
 * different issuers and audiences, so neither is accepted on the other's endpoints. No CORS: the
 * mobile app is not a browser.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties({TravelerSecurityProperties.class, InternalAuthProperties.class})
public class SecurityConfig {

  static final String DEFAULT_AUDIENCE = "traveler-app";
  static final String DEFAULT_INTERNAL_AUDIENCE = "traveler-admin-backend";

  private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

  /** /internal/**: service tokens of the admin backend only. */
  @Bean
  @Order(1)
  SecurityFilterChain internalSecurityFilterChain(
      HttpSecurity http,
      InternalJwtDecoder decoder,
      InternalAuthProperties properties,
      ProblemResponses problems)
      throws Exception {
    AuthenticationEntryPoint unauthorized = unauthorized(problems);
    AccessDeniedHandler forbidden =
        (request, response, ex) ->
            problems.write(
                response, HttpStatus.FORBIDDEN, "This caller may not use this endpoint.");
    http.securityMatcher("/internal/**")
        .csrf(AbstractHttpConfigurer::disable)
        .cors(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth -> {
          if (properties.permitAll()) {
            log.warn("traveler.internal-auth.permit-all is on: /internal/** needs no token");
            auth.anyRequest().permitAll();
          } else {
            auth.anyRequest().authenticated();
          }
        })
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(jwt ->
                    jwt.decoder(decoder.decoder())
                        .jwtAuthenticationConverter(token ->
                            new JwtAuthenticationToken(
                                token,
                                AuthorityUtils.createAuthorityList("ROLE_ADMIN_BACKEND"),
                                token.getSubject())))
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler(forbidden))
        .exceptionHandling(exceptions ->
            exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden));
    return http.build();
  }

  @Bean
  @Order(2)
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
    return decoder(
        properties.issuer(),
        properties.jwkSetUri(),
        properties.audience(),
        DEFAULT_AUDIENCE,
        "traveler.security");
  }

  @Bean
  InternalJwtDecoder internalJwtDecoder(InternalAuthProperties properties) {
    return new InternalJwtDecoder(
        decoder(
            properties.issuer(),
            properties.jwkSetUri(),
            properties.audience(),
            DEFAULT_INTERNAL_AUDIENCE,
            "traveler.internal-auth"));
  }

  private static JwtDecoder decoder(
      String issuer, String jwkSetUri, String audience, String defaultAudience, String prefix) {
    if (!StringUtils.hasText(issuer) || !StringUtils.hasText(jwkSetUri)) {
      log.warn(
          "{}.issuer or {}.jwk-set-uri is not set: every access token is rejected", prefix, prefix);
      return token -> {
        throw new BadJwtException("Access token validation is not configured");
      };
    }
    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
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
    decoder.setJwtValidator(
        tokenValidator(issuer, StringUtils.hasText(audience) ? audience : defaultAudience));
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
