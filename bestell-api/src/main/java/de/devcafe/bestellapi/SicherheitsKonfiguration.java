package de.devcafe.bestellapi;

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

/** Die Bestell-API nimmt nur Access Tokens an, die für sie ausgestellt sind (REQ-037). */
@Configuration
class SicherheitsKonfiguration {

  static final String EMPFAENGER = "bestell-api";

  // Nennt die Einstellung, nie ihren Wert: Er kann Zugangsdaten enthalten.
  static final String AUSSTELLER_UNGUELTIG =
      "bestell-api.issuer muss eine https-Adresse ohne Benutzerangabe sein (http nur für 127.0.0.1, ::1 oder localhost).";

  // Schreibweisen, wie URI.getHost sie liefert.
  private static final Set<String> EIGENER_RECHNER = Set.of("127.0.0.1", "[::1]", "localhost");

  private static final String METADATEN_FILTER = "metadaten";

  @Bean
  JwtDecoder jwtDecoder(@Value("${bestell-api.issuer}") String issuer) {
    pruefeAussteller(issuer);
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

  /** Über diese Adresse kommen die Signaturschlüssel: Ungeschützt ließen sie sich unterwegs austauschen. */
  private static void pruefeAussteller(String issuer) {
    URI adresse;
    try {
      adresse = new URI(issuer);
    } catch (URISyntaxException fehler) {
      // Ohne Ursache: Ihre Meldung enthält den Wert.
      throw new IllegalStateException(AUSSTELLER_UNGUELTIG);
    }
    var rechner = adresse.getHost();
    var geschuetzt = "https".equalsIgnoreCase(adresse.getScheme())
        || "http".equalsIgnoreCase(adresse.getScheme()) && rechner != null && EIGENER_RECHNER.contains(rechner);
    if (!geschuetzt || rechner == null || adresse.getRawUserInfo() != null) {
      throw new IllegalStateException(AUSSTELLER_UNGUELTIG);
    }
  }

  @Bean
  SecurityFilterChain filterKette(HttpSecurity http) throws Exception {
    return http
        .authorizeHttpRequests(a -> a
            // Nur die interne Weiterleitung nach einem Fehler; ein Aufruf von /error von außen bleibt gesperrt.
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Nur die Bereitschaft für den Container; der Eingang leitet diesen Pfad nicht weiter.
            .requestMatchers(HttpMethod.GET, "/intern/bereit").permitAll()
            .requestMatchers(HttpMethod.GET, "/api/bestellungen").authenticated()
            // Gesperrt, solange nicht ausdrücklich erlaubt: Ein neuer Endpunkt ist nicht versehentlich erreichbar.
            .anyRequest().denyAll())
        // Sonst beantwortet Spring POST /logout selbst, mit 302 und noch vor der Prüfung des Tokens.
        .logout(l -> l.disable())
        .addFilterBefore(ohneMetadaten(), LogoutFilter.class)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
            .authenticationEntryPoint((anfrage, antwort, fehler) -> abgelehnt(anfrage, antwort))
            .withObjectPostProcessor(benannt()))
        // Der CSRF-Schutz bleibt eingeschaltet. Er greift nur ohne Bearer-Token, also bei einer Anfrage ohne
        // Anmeldung: Dafür ist 401 die richtige Antwort, nicht 403 (REQ-037).
        // Mit gültigem Token landet hier nur ein gesperrter Pfad. Die Antwort ist 404 wie beim BFF: 401 würde das
        // Token zu Unrecht ablehnen, 403 nach einer fehlenden Berechtigung klingen, die es hier nicht gibt.
        .exceptionHandling(e -> e.accessDeniedHandler((anfrage, antwort, fehler) -> {
          if (anfrage.getUserPrincipal() == null) {
            abgelehnt(anfrage, antwort);
          } else {
            problem(antwort, HttpStatus.NOT_FOUND);
          }
        }))
        .build();
  }

  // Ein fester Name für den Metadaten-Filter, damit ohneMetadaten() ihn ansprechen kann.
  private static ObjectPostProcessor<OAuth2ProtectedResourceMetadataFilter> benannt() {
    return new ObjectPostProcessor<>() {
      @Override
      public <O extends OAuth2ProtectedResourceMetadataFilter> O postProcess(O filter) {
        filter.setBeanName(METADATEN_FILTER);
        return filter;
      }
    };
  }

  // Spring Security veröffentlicht sonst ohne Token Angaben unter /.well-known/oauth-protected-resource und bietet
  // dafür keinen Schalter. Als "schon gelaufen" markiert, überspringt sich dieser Filter; es gilt die Regel oben.
  private static Filter ohneMetadaten() {
    var erledigt = METADATEN_FILTER + OncePerRequestFilter.ALREADY_FILTERED_SUFFIX;
    return (anfrage, antwort, kette) -> {
      anfrage.setAttribute(erledigt, Boolean.TRUE);
      kette.doFilter(anfrage, antwort);
    };
  }

  private static void abgelehnt(HttpServletRequest anfrage, HttpServletResponse antwort) throws IOException {
    antwort.setHeader("WWW-Authenticate", "Bearer");
    problem(antwort, HttpStatus.UNAUTHORIZED);
  }

  // Ohne Gründe: Meldungen zur Prüfung des Tokens sind interne Details (RFC 9457).
  private static void problem(HttpServletResponse antwort, HttpStatus status) throws IOException {
    antwort.setStatus(status.value());
    antwort.setContentType("application/problem+json");
    antwort.getWriter().write("{\"title\":\"%s\",\"status\":%d}".formatted(status.getReasonPhrase(), status.value()));
  }
}
