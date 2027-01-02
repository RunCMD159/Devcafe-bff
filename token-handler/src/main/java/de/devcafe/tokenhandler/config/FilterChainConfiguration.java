package de.devcafe.tokenhandler.config;

import de.devcafe.tokenhandler.store.PendingLogins;
import de.devcafe.tokenhandler.store.Sessions;
import de.devcafe.tokenhandler.login.LoginSetup;
import de.devcafe.tokenhandler.login.LogoutController;
import de.devcafe.tokenhandler.login.IdentityServerConnection;
import de.devcafe.tokenhandler.login.TokenRefresh;
import de.devcafe.tokenhandler.login.Registration;
import de.devcafe.tokenhandler.web.ProblemResponses;
import de.devcafe.tokenhandler.web.UserController;
import de.devcafe.tokenhandler.web.CsrfHeaderFilter;
import de.devcafe.tokenhandler.web.SessionFilter;
import de.devcafe.tokenhandler.web.TokenErrorResponses;
import de.devcafe.tokenhandler.web.RejectedRequest;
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
 * The filter chains of the library. The first one applies only to the protected paths and {@code /bff/**}; the
 * application stays responsible for everything else. What none of its chains covers is blocked by the second one.
 *
 * <p>The second one is necessary because Spring Boot omits its own default chain as soon as there is any chain: without
 * it, all other paths would be reachable without authentication and without CSRF protection. A chain of the application
 * for all requests keeps the full responsibility.
 *
 * <p>Limit: the library never grants CORS permission on its paths. This applies to Spring Security. A servlet filter
 * {@code CorsFilter} that the application itself places in front of Spring Security answers earlier and is not affected
 * by this; an application must not grant permission for protected paths this way.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FilterChainConfiguration {

  private static final String PROTECTED = "tokenHandlerFilterChain";
  private static final String REMAINING = "tokenHandlerRemainingChain";

  // Very early: a chain of the application without an order must not take over the protected paths.
  @Bean(PROTECTED)
  @Order(Ordered.HIGHEST_PRECEDENCE + 100)
  SecurityFilterChain protectedChain(HttpSecurity http, TokenHandlerProperties properties,
      Sessions sessions, PendingLogins logins, IdentityServerConnection connection) {
    var registration = new Registration(properties.issuer(), properties.clientId(),
        properties.clientSecret(), properties.redirectUri(), properties.scopes(), connection);
    new LoginSetup(sessions, logins, properties.pendingLogins().validity(), registration, connection)
        .setUp(http);
    var paths = new ArrayList<>(properties.protectedPaths());
    paths.add("/bff/**");
    // Login and callback are navigations of the browser: they do not have a session yet and never carry custom headers.
    var authentication = LoginSetup.withoutActiveSession();
    return http
        .securityMatcher(paths.toArray(String[]::new))
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            .requestMatchers(authentication).permitAll()
            .anyRequest().authenticated())
        // Replaced, not switched off: instead of the Spring token, CsrfHeaderFilter checks the mandatory header on
        // every path of this chain (REQ-034). It is placed behind the authentication check, so that 401 follows without
        // a session (REQ-033).
        .csrf(c -> c.disable())
        .addFilterBefore(new SessionFilter(sessions, authentication), AnonymousAuthenticationFilter.class)
        .addFilterAfter(new CsrfHeaderFilter(authentication), AuthorizationFilter.class)
        // Spring Security grants no CORS permission here, even if the application has set one up: a preflight carries
        // no cookie, ends with 401, and the browser does not send the mandatory header (REQ-034). For the limit of a
        // CorsFilter placed in front see the class Javadoc.
        .cors(c -> c.disable())
        // Sessions live in the store of the library (ADR 0002): an HttpSession would be a second one that neither expiry
        // nor logout ends. Saved requests would need one too.
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        // There shall be no Spring /logout; POST /bff/logout is LogoutController.
        .logout(l -> l.disable())
        .exceptionHandling(x -> x.authenticationEntryPoint(
            (request, response, error) -> ProblemResponses.problem(response, HttpStatus.UNAUTHORIZED)))
        // setHeader instead of the Spring default: that one gives way as soon as the application or a forwarded
        // response sets Cache-Control itself (NFR-015).
        .headers(h -> h
            .cacheControl(c -> c.disable())
            .addHeaderWriter((request, response) -> response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")))
        .build();
  }

  // Directly behind the protected chain, so before those of the application: as "any request" at the end it would
  // conflict with such a chain of the application, and startup would abort.
  @Bean(REMAINING)
  @Order(Ordered.HIGHEST_PRECEDENCE + 101)
  SecurityFilterChain remainingChain(HttpSecurity http, ConfigurableListableBeanFactory beans) {
    return http
        .securityMatcher(notCoveredByApplicationChain(beans))
        .authorizeHttpRequests(a -> a
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            .anyRequest().denyAll())
        // The CSRF protection of Spring stays. The token lives in the cookie, so that no HttpSession is created (ADR
        // 0002).
        .csrf(c -> c.csrfTokenRepository(new CookieCsrfTokenRepository()))
        // This chain only denies: no CORS permission, no request saved in an HttpSession, and no Spring /logout that
        // would answer before the denial.
        .cors(c -> c.disable())
        .requestCache(r -> r.requestCache(new NullRequestCache()))
        .logout(l -> l.disable())
        .exceptionHandling(x -> x
            .authenticationEntryPoint(
                (request, response, error) -> ProblemResponses.problem(response, HttpStatus.UNAUTHORIZED))
            .accessDeniedHandler((request, response, error) -> ProblemResponses.problem(response, HttpStatus.FORBIDDEN)))
        .build();
  }

  /** Applies to the whole application; an own bean of the application replaces it. */
  @Bean
  @ConditionalOnMissingBean(RequestRejectedHandler.class)
  RejectedRequest rejectedRequest() {
    return new RejectedRequest();
  }

  /**
   * Connection to the identity server. The truststore of the JVM is trusted ({@code javax.net.ssl.*}); only a bean
   * named {@code tokenHandlerSslContext} replaces it (for tests), timeout and ban on redirects remain.
   */
  @Bean
  IdentityServerConnection identityServerConnection(
      @Qualifier("tokenHandlerSslContext") ObjectProvider<SSLContext> trust) {
    return new IdentityServerConnection(trust.getIfAvailable());
  }

  @Bean
  TokenRefresh accessTokens(Sessions sessions, IdentityServerConnection connection) {
    return new TokenRefresh(sessions, connection);
  }

  @Bean
  TokenErrorResponses tokenErrorResponses() {
    return new TokenErrorResponses();
  }

  @Bean
  UserController userController() {
    return new UserController();
  }

  @Bean
  LogoutController logoutController(Sessions sessions, IdentityServerConnection connection,
      TokenHandlerProperties properties) {
    return new LogoutController(sessions, connection, properties.logoutRedirectUri());
  }

  /**
   * Matches requests for which the application has no chain of its own. Its chains are only fetched at the first
   * request: before that not all of them are built yet.
   */
  private static RequestMatcher notCoveredByApplicationChain(ConfigurableListableBeanFactory beans) {
    var chains = SingletonSupplier.of(() -> Arrays
        .stream(beans.getBeanNamesForType(SecurityFilterChain.class))
        .filter(name -> !name.equals(PROTECTED) && !name.equals(REMAINING))
        .map(name -> beans.getBean(name, SecurityFilterChain.class))
        .toList());
    return request -> chains.obtain().stream().noneMatch(chain -> chain.matches(request));
  }
}
