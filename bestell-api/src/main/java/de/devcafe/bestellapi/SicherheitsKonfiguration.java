package de.devcafe.bestellapi;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/** Die Bestell-API nimmt nur Access Tokens an, die für sie ausgestellt sind (REQ-037). */
@Configuration
class SicherheitsKonfiguration {

  static final String EMPFAENGER = "bestell-api";

  @Bean
  JwtDecoder jwtDecoder(@Value("${bestell-api.issuer}") String issuer) {
    // Feste Adresse der Schlüssel statt Discovery: Die API startet, ohne den Identity Server zu erreichen.
    // Geladen wird erst beim ersten Token; der Aussteller wird trotzdem bei jedem Token geprüft.
    var decoder = NimbusJwtDecoder.withJwkSetUri(issuer + "/protocol/openid-connect/certs").build();
    // Ohne Toleranz beim Ablauf: Der Standard (60 Sekunden) würde die Laufzeit von 60 Sekunden verdoppeln. Alle
    // Container nutzen dieselbe Uhr des Rechners.
    var zeit = new JwtTimestampValidator(Duration.ZERO);
    zeit.setAllowEmptyExpiryClaim(false);
    // Der Empfänger verhindert, dass ein Token für einen anderen Dienst hier gilt.
    var empfaenger = new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(EMPFAENGER));
    decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<Jwt>(zeit, new JwtIssuerValidator(issuer), empfaenger));
    return decoder;
  }

  @Bean
  SecurityFilterChain filterKette(HttpSecurity http) throws Exception {
    return http
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Nur die Bereitschaft für den Container; der Eingang leitet diesen Pfad nicht weiter.
            .requestMatchers("/intern/bereit").permitAll()
            .anyRequest().authenticated())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
            .authenticationEntryPoint((anfrage, antwort, fehler) -> abgelehnt(anfrage, antwort)))
        // Der CSRF-Schutz bleibt eingeschaltet. Er greift nur ohne Bearer-Token, also bei einer Anfrage ohne
        // Anmeldung: Dafür ist 401 die richtige Antwort, nicht 403 (REQ-037).
        .exceptionHandling(e -> e.accessDeniedHandler((anfrage, antwort, fehler) -> abgelehnt(anfrage, antwort)))
        .build();
  }

  // Ohne Gründe: Meldungen zur Prüfung des Tokens sind interne Details (RFC 9457).
  private static void abgelehnt(HttpServletRequest anfrage, HttpServletResponse antwort) throws IOException {
    antwort.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    antwort.setHeader("WWW-Authenticate", "Bearer");
    antwort.setContentType("application/problem+json");
    antwort.getWriter().write("{\"title\":\"Unauthorized\",\"status\":401}");
  }
}
