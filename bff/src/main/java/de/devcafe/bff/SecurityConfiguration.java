package de.devcafe.bff;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Login mit den Bordmitteln von Spring Security (REQ-025, REQ-032). Vorläufig: T-033 ersetzt diesen Teil durch die
 * Library token-handler.
 */
@Configuration
@EnableConfigurationProperties(BffEinstellungen.class)
class SicherheitsKonfiguration {

  static final String REGISTRIERUNG = "keycloak";
  private static final Logger LOG = LoggerFactory.getLogger(SicherheitsKonfiguration.class);

  @Bean
  ClientRegistrationRepository clients(BffEinstellungen e) {
    // Alle Adressen ausdrücklich statt Discovery: Sonst bräuchte das BFF beim Start den Eingang, der selbst auf das
    // BFF wartet. Der Aussteller ist gesetzt und wird damit im ID Token geprüft. PKCE (S256) ist Standard.
    var oidc = e.issuer() + "/protocol/openid-connect";
    return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId(REGISTRIERUNG)
        .clientId(e.clientId())
        .clientSecret(e.clientSecret())
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(e.redirectUri())
        .scope("openid", "profile", "basic")
        .issuerUri(e.issuer())
        .authorizationUri(oidc + "/auth")
        .tokenUri(oidc + "/token")
        .jwkSetUri(oidc + "/certs")
        .userNameAttributeName("sub")
        .build());
  }

  // Tokens je Session im Speicher des BFF (REQ-029). Der Standard von Spring ordnet sie dem Benutzernamen zu; zwei
  // Sessions desselben Benutzers teilten sich dann ein Token.
  @Bean
  OAuth2AuthorizedClientRepository tokens() {
    return new HttpSessionOAuth2AuthorizedClientRepository();
  }

  @Bean
  SecurityFilterChain filterKette(HttpSecurity http, ClientRegistrationRepository clients) throws Exception {
    var loginCookie = new LoginCookieAblage(Clock.systemUTC(), 1000);
    return http
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Nur die Bereitschaft für den Container; der Eingang leitet diesen Pfad nicht weiter.
            .requestMatchers("/intern/bereit").permitAll()
            .anyRequest().authenticated())
        .oauth2Login(o -> o
            // Ersetzt die erzeugte Anmeldeseite von Spring.
            .loginPage("/bff/login")
            .authorizationEndpoint(a -> a
                .authorizationRequestResolver(loginStart(clients))
                .authorizationRequestRepository(loginCookie))
            .redirectionEndpoint(r -> r.baseUri("/bff/callback"))
            .successHandler((anfrage, antwort, anmeldung) -> {
              // 303 mit relativem Ziel: keine aus der Anfrage abgeleitete Adresse, kein offenes Weiterleiten.
              antwort.setStatus(HttpServletResponse.SC_SEE_OTHER);
              antwort.setHeader("Location", "/");
            })
            .failureHandler((anfrage, antwort, fehler) -> {
              protokolliere(fehler);
              Antworten.problem(antwort, HttpServletResponse.SC_BAD_REQUEST, "Login fehlgeschlagen");
            }))
        // API-Aufrufe ohne Session erhalten 401 statt einer Weiterleitung, und es entsteht keine Session dafür.
        .exceptionHandling(x -> x.authenticationEntryPoint(
            (anfrage, antwort, fehler) -> Antworten.problem(antwort, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized")))
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        // Ersetzt, nicht abgeschaltet: Statt Springs Token prüft CsrfHeaderFilter den Pflicht-Header (REQ-034).
        // Er steht hinter der Anmeldeprüfung, damit ohne Session 401 und nicht 403 folgt (REQ-033).
        .csrf(c -> c.disable())
        .addFilterAfter(new CsrfHeaderFilter(), AuthorizationFilter.class)
        // Logout folgt mit T-033; Springs eigener Endpunkt /logout soll bis dahin nicht existieren.
        .logout(l -> l.disable())
        .build();
  }

  private static OAuth2AuthorizationRequestResolver loginStart(ClientRegistrationRepository clients) {
    var standard = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
    var login = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/bff/login");
    return new OAuth2AuthorizationRequestResolver() {
      @Override
      public OAuth2AuthorizationRequest resolve(HttpServletRequest anfrage) {
        return login.matches(anfrage) ? standard.resolve(anfrage, REGISTRIERUNG) : null;
      }

      @Override
      public OAuth2AuthorizationRequest resolve(HttpServletRequest anfrage, String registrierung) {
        return null;
      }
    };
  }

  // Nur Art des Fehlers: Meldungen könnten code, state oder Antworten des Identity Servers enthalten (NFR-016). Auch
  // der Fehlercode kommt vom Aufrufer und wird deshalb nur in harmloser Form übernommen.
  private static void protokolliere(AuthenticationException fehler) {
    var art = fehler instanceof OAuth2AuthenticationException o
        && o.getError().getErrorCode().matches("[a-z_]{1,40}") ? o.getError().getErrorCode() : "unbekannt";
    LOG.warn("Login fehlgeschlagen: {} ({})", art,
        NestedExceptionUtils.getMostSpecificCause(fehler).getClass().getSimpleName());
  }
}
