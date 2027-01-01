package de.devcafe.tokenhandler.konfiguration;

import de.devcafe.tokenhandler.ablage.OffeneLogins;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import de.devcafe.tokenhandler.anmeldung.Anmeldung;
import de.devcafe.tokenhandler.anmeldung.IdentityServerVerbindung;
import de.devcafe.tokenhandler.anmeldung.TokenErneuerung;
import de.devcafe.tokenhandler.anmeldung.Registrierung;
import de.devcafe.tokenhandler.web.Antworten;
import de.devcafe.tokenhandler.web.BenutzerController;
import de.devcafe.tokenhandler.web.CsrfHeaderFilter;
import de.devcafe.tokenhandler.web.SitzungsFilter;
import de.devcafe.tokenhandler.web.TokenFehlerAntwort;
import de.devcafe.tokenhandler.web.UnzulaessigeAnfrage;
import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.Arrays;
import javax.net.ssl.SSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.function.SingletonSupplier;

/**
 * Die Filterketten der Library. Die erste gilt nur für die geschützten Pfade und {@code /bff/**}; für alles andere
 * bleibt die Anwendung zuständig. Was keine ihrer Ketten erfasst, sperrt die zweite.
 *
 * <p>Die zweite ist nötig, weil Spring Boot seine eigene Standardkette weglässt, sobald es irgendeine Kette gibt: Ohne
 * sie wären alle übrigen Pfade ohne Anmeldung und ohne CSRF-Schutz erreichbar. Eine Kette der Anwendung für alle
 * Anfragen behält die volle Verantwortung.
 *
 * <p>Grenze: Die Library gibt auf ihren Pfaden nie eine CORS-Freigabe. Das gilt für Spring Security. Ein Servlet-Filter
 * {@code CorsFilter}, den die Anwendung selbst vor Spring Security einhängt, antwortet vorher und bleibt davon
 * unberührt; eine Anwendung darf so keine Freigabe für geschützte Pfade erteilen.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FilterkettenKonfiguration {

  private static final String GESCHUETZT = "tokenHandlerFilterKette";
  private static final String UEBRIGE = "tokenHandlerUebrigeKette";

  // Sehr weit vorne: Eine Kette der Anwendung ohne Reihenfolge darf die geschützten Pfade nicht übernehmen.
  @Bean(GESCHUETZT)
  @Order(Ordered.HIGHEST_PRECEDENCE + 100)
  SecurityFilterChain geschuetzteKette(HttpSecurity http, TokenHandlerEinstellungen einstellungen,
      Sitzungen sitzungen, OffeneLogins logins, IdentityServerVerbindung verbindung) {
    var registrierung = new Registrierung(einstellungen.issuer(), einstellungen.clientId(),
        einstellungen.clientSecret(), einstellungen.redirectUri(), einstellungen.scopes(), verbindung);
    new Anmeldung(sitzungen, logins, einstellungen.offeneLogins().gueltigkeit(), registrierung, verbindung)
        .einrichten(http);
    var pfade = new ArrayList<>(einstellungen.geschuetztePfade());
    pfade.add("/bff/**");
    // Login und Callback sind Navigationen des Browsers: Sie haben noch keine Session und tragen nie eigene Header.
    var anmeldung = Anmeldung.ohneSitzung();
    return http
        .securityMatcher(pfade.toArray(String[]::new))
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            .requestMatchers(anmeldung).permitAll()
            .anyRequest().authenticated())
        // Ersetzt, nicht abgeschaltet: Statt Springs Token prüft CsrfHeaderFilter auf jedem Pfad dieser Kette den
        // Pflicht-Header (REQ-034). Er steht hinter der Anmeldeprüfung, damit ohne Session 401 folgt (REQ-033).
        .csrf(c -> c.disable())
        .addFilterBefore(new SitzungsFilter(sitzungen, anmeldung), AnonymousAuthenticationFilter.class)
        .addFilterAfter(new CsrfHeaderFilter(anmeldung), AuthorizationFilter.class)
        // Spring Security erteilt hier keine CORS-Freigabe, auch wenn die Anwendung eine eingerichtet hat: Ein
        // Preflight trägt kein Cookie, endet mit 401, und der Browser sendet den Pflicht-Header nicht (REQ-034).
        // Grenze eines vorgeschalteten CorsFilter: siehe Javadoc der Klasse.
        .cors(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        // Springs /logout soll es nicht geben; POST /bff/logout folgt mit T-032.
        .logout(l -> l.disable())
        .exceptionHandling(x -> x.authenticationEntryPoint(
            (anfrage, antwort, fehler) -> Antworten.problem(antwort, HttpStatus.UNAUTHORIZED)))
        // setHeader statt Springs Voreinstellung: Die weicht, sobald die Anwendung oder eine weitergeleitete Antwort
        // selbst Cache-Control setzt (NFR-015).
        .headers(h -> h
            .cacheControl(c -> c.disable())
            .addHeaderWriter((anfrage, antwort) -> antwort.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")))
        .build();
  }

  // Direkt hinter der geschützten Kette, also vor denen der Anwendung: Als "alle Anfragen" am Ende stünde sie neben
  // einer solchen Kette der Anwendung im Konflikt, und der Start bräche ab.
  @Bean(UEBRIGE)
  @Order(Ordered.HIGHEST_PRECEDENCE + 101)
  SecurityFilterChain uebrigeKette(HttpSecurity http, ConfigurableListableBeanFactory beans) {
    return http
        .securityMatcher(vonKeinerKetteDerAnwendungErfasst(beans))
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            .anyRequest().denyAll())
        // Springs CSRF-Schutz bleibt. Das Token liegt im Cookie, damit keine HttpSession entsteht (ADR 0002).
        .csrf(c -> c.csrfTokenRepository(new CookieCsrfTokenRepository()))
        .cors(c -> c.disable())
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        .logout(l -> l.disable())
        .exceptionHandling(x -> x
            .authenticationEntryPoint(
                (anfrage, antwort, fehler) -> Antworten.problem(antwort, HttpStatus.UNAUTHORIZED))
            .accessDeniedHandler((anfrage, antwort, fehler) -> Antworten.problem(antwort, HttpStatus.FORBIDDEN)))
        .build();
  }

  /** Gilt für die ganze Anwendung; eine eigene Bean der Anwendung ersetzt sie. */
  @Bean
  @ConditionalOnMissingBean(RequestRejectedHandler.class)
  UnzulaessigeAnfrage unzulaessigeAnfrage() {
    return new UnzulaessigeAnfrage();
  }

  /**
   * Verbindung zum Identity Server. Vertraut wird dem Truststore der JVM ({@code javax.net.ssl.*}); nur eine Bean namens
   * {@code tokenHandlerSslContext} ersetzt ihn (für Tests), Zeitlimit und Verbot der Weiterleitung bleiben.
   */
  @Bean
  IdentityServerVerbindung identityServerVerbindung(
      @Qualifier("tokenHandlerSslContext") ObjectProvider<SSLContext> vertrauen) {
    return new IdentityServerVerbindung(vertrauen.getIfAvailable());
  }

  @Bean
  TokenErneuerung accessTokens(Sitzungen sitzungen, IdentityServerVerbindung verbindung) {
    return new TokenErneuerung(sitzungen, verbindung);
  }

  @Bean
  TokenFehlerAntwort tokenFehlerAntwort() {
    return new TokenFehlerAntwort();
  }

  @Bean
  BenutzerController benutzerController() {
    return new BenutzerController();
  }

  /**
   * Passt auf Anfragen, für die die Anwendung keine eigene Kette hat. Deren Ketten werden erst bei der ersten Anfrage
   * geholt: Vorher sind sie noch nicht alle gebaut.
   */
  private static RequestMatcher vonKeinerKetteDerAnwendungErfasst(ConfigurableListableBeanFactory beans) {
    var ketten = SingletonSupplier.of(() -> Arrays
        .stream(beans.getBeanNamesForType(SecurityFilterChain.class))
        .filter(name -> !name.equals(GESCHUETZT) && !name.equals(UEBRIGE))
        .map(name -> beans.getBean(name, SecurityFilterChain.class))
        .toList());
    return anfrage -> ketten.obtain().stream().noneMatch(kette -> kette.matches(anfrage));
  }
}
