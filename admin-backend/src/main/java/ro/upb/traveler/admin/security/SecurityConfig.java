package ro.upb.traveler.admin.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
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
 * the tourist backend: authentik's "traveler-tourist-backend" client, checked by its own decoder.
 * /admin needs an access token of authentik's "Traveler admin" provider and an active staff row.
 * The two kinds of token have different issuers and audiences, so neither is accepted on the
 * other's endpoints. Health and the OpenAPI description are public. No CORS: the gateway serves the
 * admin web app from the same origin.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties({TravelerSecurityProperties.class, InternalAuthProperties.class})
public class SecurityConfig {

  private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

  static final String DEFAULT_INTERNAL_AUDIENCE = "traveler-tourist-backend";

  private static final String PARTNER = "PARTNER";
  private static final String CITY_ADMIN = "CITY_ADMIN";
  private static final String TRAVELER_ADMIN = "TRAVELER_ADMIN";

  /**
   * Who may use which part of /admin. This is the one place that decides; the first matching rule
   * wins. A path under /admin that no rule names is denied for everybody, so a new controller has
   * to be added here (and to the access matrix test) before anybody can call it.
   *
   * <pre>
   * path                      partner  city_admin  traveler_admin
   * /admin/me                 yes      yes         yes
   * /admin/attractions/**     no       yes         yes  (includes PUT /{id}/danger, US-09)
   * /admin/staff/**           no       no          yes
   * /admin/partners/**        no       no          yes
   * /admin/rewards/**         no       no          yes
   * /admin/reward-removals    no       no          yes
   * GET /admin/features       yes      yes         yes  (the flags, for the banner)
   * /admin/features/**        no       no          yes  (details, switching a flag)
   * /admin/my-store/**        yes      no          no  (a partner's own store only)
   * /admin/statistics         no       yes         yes
   * /admin/statistics/rewards no       no          yes
   * /admin/tourists/**        no       no          yes
   * </pre>
   */
  private static void authorize(
      AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry
          auth) {
    auth.requestMatchers(
            "/actuator/health",
            "/actuator/health/**",
            "/v3/api-docs",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/error")
        .permitAll()
        .requestMatchers("/admin/me")
        .hasAnyRole(PARTNER, CITY_ADMIN, TRAVELER_ADMIN)
        .requestMatchers("/admin/attractions", "/admin/attractions/**")
        .hasAnyRole(CITY_ADMIN, TRAVELER_ADMIN)
        .requestMatchers("/admin/staff", "/admin/staff/**")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers("/admin/partners", "/admin/partners/**")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers("/admin/rewards", "/admin/rewards/**")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers("/admin/reward-removals")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers(HttpMethod.GET, "/admin/features")
        .hasAnyRole(PARTNER, CITY_ADMIN, TRAVELER_ADMIN)
        .requestMatchers("/admin/features", "/admin/features/**")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers("/admin/my-store", "/admin/my-store/**")
        .hasRole(PARTNER)
        .requestMatchers("/admin/statistics/rewards")
        .hasRole(TRAVELER_ADMIN)
        .requestMatchers("/admin/statistics")
        .hasAnyRole(CITY_ADMIN, TRAVELER_ADMIN)
        .requestMatchers("/admin/tourists", "/admin/tourists/**")
        .hasRole(TRAVELER_ADMIN)
        .anyRequest()
        .denyAll();
  }

  /** /internal/**: service tokens of the tourist backend only. */
  @Bean
  @Order(1)
  SecurityFilterChain internalSecurityFilterChain(
      HttpSecurity http,
      InternalJwtDecoder decoder,
      InternalAuthProperties properties,
      ObjectMapper objectMapper)
      throws Exception {
    AuthenticationEntryPoint unauthorized = unauthorized(objectMapper);
    AccessDeniedHandler forbidden =
        (request, response, ex) ->
            writeProblem(
                response,
                objectMapper,
                HttpStatus.FORBIDDEN,
                "This caller may not use this endpoint.");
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
                                AuthorityUtils.createAuthorityList("ROLE_TOURIST_BACKEND"),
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
      HttpSecurity http, StaffRepository staff, ObjectMapper objectMapper) throws Exception {
    AuthenticationEntryPoint unauthorized = unauthorized(objectMapper);
    AccessDeniedHandler forbidden =
        (request, response, ex) ->
            writeProblem(
                response,
                objectMapper,
                HttpStatus.FORBIDDEN,
                "Your account may not use this endpoint.");
    http.csrf(AbstractHttpConfigurer::disable)
        .cors(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(SecurityConfig::authorize)
        .oauth2ResourceServer(oauth ->
            oauth
                .jwt(jwt ->
                    jwt.jwtAuthenticationConverter(
                        token -> new JwtAuthenticationToken(token, List.of(), token.getSubject())))
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler(forbidden))
        .exceptionHandling(exceptions ->
            exceptions.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
        .addFilterAfter(
            new StaffAuthenticationFilter(staff), BearerTokenAuthenticationFilter.class);
    return http.build();
  }

  @Bean
  JwtDecoder jwtDecoder(TravelerSecurityProperties properties) {
    return decoder(
        properties.issuer(),
        properties.jwkSetUri(),
        properties.audience(),
        "traveler-admin",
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
  public static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, String audience) {
    return new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(issuer),
        new JwtClaimValidator<List<String>>(
            JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)));
  }

  private static AuthenticationEntryPoint unauthorized(ObjectMapper objectMapper) {
    BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    return (request, response, ex) -> {
      // Sets 401 and the WWW-Authenticate header.
      bearer.commence(request, response, ex);
      writeProblem(
          response, objectMapper, HttpStatus.UNAUTHORIZED, "A valid access token is required.");
    };
  }

  private static void writeProblem(
      HttpServletResponse response, ObjectMapper objectMapper, HttpStatus status, String detail)
      throws IOException {
    response.setStatus(status.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(
        response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
  }
}
