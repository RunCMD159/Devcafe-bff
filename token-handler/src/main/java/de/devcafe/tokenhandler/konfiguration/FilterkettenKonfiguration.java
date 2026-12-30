package de.devcafe.tokenhandler.konfiguration;

import de.devcafe.tokenhandler.ablage.Sitzungen;
import de.devcafe.tokenhandler.web.Antworten;
import de.devcafe.tokenhandler.web.BenutzerController;
import de.devcafe.tokenhandler.web.CsrfHeaderFilter;
import de.devcafe.tokenhandler.web.SitzungsFilter;
import de.devcafe.tokenhandler.web.UnzulaessigeAnfrage;
import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.Arrays;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Die Filterketten der Library. Die erste gilt nur für die geschützten Pfade und {@code /bff/**}; für alles andere
 * bleibt die Anwendung zuständig. Bringt sie dafür keine eigene Kette mit, sperrt die zweite den Rest.
 *
 * <p>Die zweite ist nötig, weil Spring Boot seine eigene Standardkette weglässt, sobald es irgendeine Kette gibt: Ohne
 * sie wären alle übrigen Pfade ohne Anmeldung und ohne CSRF-Schutz erreichbar.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FilterkettenKonfiguration {

  private static final String GESCHUETZT = "tokenHandlerFilterKette";

  // Sehr weit vorne: Eine Kette der Anwendung ohne Reihenfolge darf die geschützten Pfade nicht übernehmen.
  @Bean(GESCHUETZT)
  @Order(Ordered.HIGHEST_PRECEDENCE + 100)
  SecurityFilterChain geschuetzteKette(HttpSecurity http, TokenHandlerEinstellungen einstellungen,
      Sitzungen sitzungen) {
    var pfade = new ArrayList<>(einstellungen.geschuetztePfade());
    pfade.add("/bff/**");
    // Login und Callback sind Navigationen des Browsers: Sie haben noch keine Session und tragen nie eigene Header.
    var pfad = PathPatternRequestMatcher.withDefaults();
    RequestMatcher anmeldung = new OrRequestMatcher(
        pfad.matcher(HttpMethod.GET, "/bff/login"), pfad.matcher(HttpMethod.GET, "/bff/callback"));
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
        // Nie eine CORS-Freigabe, auch wenn die Anwendung eine eingerichtet hat: Ein Preflight trägt kein Cookie,
        // endet deshalb mit 401, und der Browser sendet den Pflicht-Header nicht (REQ-034).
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

  @Bean
  @Order(Ordered.LOWEST_PRECEDENCE)
  @Conditional(KeineEigeneFilterkette.class)
  SecurityFilterChain tokenHandlerUebrigeKette(HttpSecurity http) {
    return http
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

  @Bean
  BenutzerController benutzerController() {
    return new BenutzerController();
  }

  /** Die Anwendung hat keine Filterkette; die geschützte Kette der Library zählt nicht mit. */
  static class KeineEigeneFilterkette implements Condition {
    @Override
    public boolean matches(ConditionContext kontext, AnnotatedTypeMetadata metadaten) {
      return Arrays.stream(kontext.getBeanFactory().getBeanNamesForType(SecurityFilterChain.class, true, false))
          .allMatch(GESCHUETZT::equals);
    }
  }
}
