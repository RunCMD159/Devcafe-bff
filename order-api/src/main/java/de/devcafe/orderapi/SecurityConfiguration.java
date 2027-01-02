package de.devcafe.orderapi;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.OAuth2ProtectedResourceMetadataFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/** The order API accepts only access tokens that were issued for it (REQ-037). */
@Configuration
class SecurityConfiguration {

  static final String AUDIENCE = "order-api";

  // Names the property, never its value: it can contain credentials.
  static final String INVALID_ISSUER =
      "order-api.issuer must be an https address without user info (http only for 127.0.0.1, ::1 or localhost).";

  // Spellings as URI.getHost delivers them.
  private static final Set<String> LOCAL_HOSTS = Set.of("127.0.0.1", "[::1]", "localhost");

  private static final String METADATA_FILTER = "metadata";

  @Bean
  JwtDecoder jwtDecoder(@Value("${order-api.issuer}") String issuer) {
    validateIssuer(issuer);
    // Fixed address of the keys instead of discovery: the API starts without reaching the identity server. They are
    // only loaded at the first token; the issuer is still checked for every token.
    var decoder = NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs").build();
    // Without tolerance at expiry: the default (60 seconds) would double the lifetime of 60 seconds. All containers use
    // the same clock of the machine.
    var time = new JwtTimestampValidator(Duration.ZERO);
    time.setAllowEmptyExpiryClaim(false);
    // The audience prevents a token for another service from being valid here.
    var audience = new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(AUDIENCE));
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(time, new JwtIssuerValidator(issuer), audience));
    return decoder;
  }

  /** The signature keys come through this address: unprotected they could be exchanged on the way. */
  private static void validateIssuer(String issuer) {
    URI address;
    try {
      address = new URI(issuer);
    } catch (URISyntaxException error) {
      // Without cause: its message contains the value.
      throw new IllegalStateException(INVALID_ISSUER);
    }
    var host = address.getHost();
    var guarded = "https".equalsIgnoreCase(address.getScheme())
        || "http".equalsIgnoreCase(address.getScheme()) && host != null && LOCAL_HOSTS.contains(host);
    if (!guarded || host == null || address.getRawUserInfo() != null) {
      throw new IllegalStateException(INVALID_ISSUER);
    }
  }

  @Bean
  SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
    return http
        .authorizeHttpRequests(a -> a
            // Only the internal forward after an error; a call of /error from outside stays blocked.
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Only the readiness for the container; the gateway does not forward this path.
            .requestMatchers(HttpMethod.GET, "/internal/ready").permitAll()
            .requestMatchers(HttpMethod.GET, "/api/bestellungen").authenticated()
            // Blocked unless explicitly permitted: a new endpoint is not reachable by accident.
            .anyRequest().denyAll())
        // Otherwise Spring answers POST /logout itself, with 302 and even before the token is checked.
        .logout(l -> l.disable())
        .addFilterBefore(withoutMetadata(), LogoutFilter.class)
        // Every request has to prove itself with its token: no session may stand in for it (REQ-037).
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
            .authenticationEntryPoint((request, response, error) -> rejected(request, response))
            .withObjectPostProcessor(named()))
        // The CSRF protection stays switched on. It only applies without a bearer token, that is for a request without
        // authentication: for that 401 is the right answer, not 403 (REQ-037). With a valid token only a blocked path
        // arrives here. The response is 404 as with the BFF: 401 would wrongly reject the token, 403 would sound like a
        // missing permission, which does not exist here.
        .exceptionHandling(e -> e.accessDeniedHandler((request, response, error) -> {
          if (request.getUserPrincipal() == null) {
            rejected(request, response);
          } else {
            problem(response, HttpStatus.NOT_FOUND);
          }
        }))
        .build();
  }

  // A fixed name for the metadata filter, so that withoutMetadata() can address it.
  private static ObjectPostProcessor<OAuth2ProtectedResourceMetadataFilter> named() {
    return new ObjectPostProcessor<>() {
      @Override
      public <O extends OAuth2ProtectedResourceMetadataFilter> O postProcess(O filter) {
        filter.setBeanName(METADATA_FILTER);
        return filter;
      }
    };
  }

  // Spring Security otherwise publishes metadata under /.well-known/oauth-protected-resource without a token and offers
  // no switch for it. Marked as "already run", this filter skips itself; the rule above applies.
  private static Filter withoutMetadata() {
    var done = METADATA_FILTER + OncePerRequestFilter.ALREADY_FILTERED_SUFFIX;
    return (request, response, chain) -> {
      request.setAttribute(done, Boolean.TRUE);
      chain.doFilter(request, response);
    };
  }

  private static void rejected(HttpServletRequest request, HttpServletResponse response) throws IOException {
    // A 401 has to name the expected scheme (RFC 6750 3); without an error description, which would reveal details.
    response.setHeader("WWW-Authenticate", "Bearer");
    problem(response, HttpStatus.UNAUTHORIZED);
  }

  // Without reasons: messages about the check of the token are internal details (RFC 9457).
  private static void problem(HttpServletResponse response, HttpStatus status) throws IOException {
    response.setStatus(status.value());
    response.setContentType("application/problem+json");
    response.getWriter().write("{\"title\":\"%s\",\"status\":%d}".formatted(status.getReasonPhrase(), status.value()));
  }
}
