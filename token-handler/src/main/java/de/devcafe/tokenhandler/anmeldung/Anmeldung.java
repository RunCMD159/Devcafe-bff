package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.ablage.OffeneLogins;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpMethod;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcAuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.converter.ClaimTypeConverter;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

/**
 * Richtet {@code /bff/login} und {@code /bff/callback} ein. Das Protokoll (Authorization Code, PKCE, state, Nonce,
 * Prüfung des ID Token) kommt vollständig von Spring Security (ADR 0002); hier stehen nur dessen Erweiterungspunkte.
 */
public class Anmeldung {

  private static final String LOGIN = "/bff/login";
  private static final String CALLBACK = "/bff/callback";

  private final Sitzungen sitzungen;
  private final OffeneLogins logins;
  private final Duration loginGueltigkeit;
  private final Registrierung registrierung;
  private final IdentityServerVerbindung verbindung;

  public Anmeldung(Sitzungen sitzungen, OffeneLogins logins, Duration loginGueltigkeit, Registrierung registrierung,
      IdentityServerVerbindung verbindung) {
    this.sitzungen = sitzungen;
    this.logins = logins;
    this.loginGueltigkeit = loginGueltigkeit;
    this.registrierung = registrierung;
    this.verbindung = verbindung;
  }

  /** Die beiden Navigationen des Browsers: ohne Session und ohne eigene Header. */
  public static RequestMatcher ohneSitzung() {
    var pfad = PathPatternRequestMatcher.withDefaults();
    return new OrRequestMatcher(pfad.matcher(HttpMethod.GET, LOGIN), pfad.matcher(HttpMethod.GET, CALLBACK));
  }

  public void einrichten(HttpSecurity http) {
    var pfad = PathPatternRequestMatcher.withDefaults();
    var login = pfad.matcher(HttpMethod.GET, LOGIN);
    var callback = pfad.matcher(CALLBACK);
    var fehler = new LoginFehler();
    var tokens = new TokenUebergabe();
    http
        .oauth2Login(o -> {
          o.clientRegistrationRepository(registrierung)
              .authorizedClientRepository(tokens)
              // Ersetzt die erzeugte Anmeldeseite von Spring.
              .loginPage(LOGIN)
              .authorizationEndpoint(a -> a
                  .authorizationRequestResolver(nurLogin(login))
                  .authorizationRequestRepository(new LoginAblage(logins, loginGueltigkeit)))
              .redirectionEndpoint(r -> r.baseUri(CALLBACK))
              .tokenEndpoint(t -> t.accessTokenResponseClient(tokenAbruf()))
              // Ausdrücklich, damit keine Bean der Anwendung den Benutzer anders bestimmt.
              .userInfoEndpoint(u -> u.oidcUserService(new OidcUserService()))
              .successHandler(new LoginErfolg(sitzungen, tokens))
              .failureHandler(fehler);
          // Spring nimmt den Decoder nur aus einer Bean; die würde auch fremde Logins der Anwendung betreffen.
          o.addObjectPostProcessor(mitDecoder(idTokenPruefung()));
        })
        .addFilterBefore(new AnmeldeFilter(login, callback, registrierung, fehler),
            OAuth2AuthorizationRequestRedirectFilter.class)
        // Der Callback trägt den Code in der Adresse; er darf nicht als Referer weitergehen.
        .headers(h -> h.addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
            new OrRequestMatcher(pfad.matcher(LOGIN), callback),
            new ReferrerPolicyHeaderWriter(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))));
  }

  // Nur GET /bff/login beginnt einen Login, nie eine Ausnahme aus dem Code der Anwendung oder ein anderer Pfad.
  private OAuth2AuthorizationRequestResolver nurLogin(RequestMatcher login) {
    var standard = new DefaultOAuth2AuthorizationRequestResolver(registrierung, "/oauth2/authorization");
    return new OAuth2AuthorizationRequestResolver() {
      @Override
      public OAuth2AuthorizationRequest resolve(HttpServletRequest anfrage) {
        return login.matches(anfrage) ? standard.resolve(anfrage, Registrierung.KENNUNG) : null;
      }

      @Override
      public OAuth2AuthorizationRequest resolve(HttpServletRequest anfrage, String kennung) {
        return null;
      }
    };
  }

  private OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenAbruf() {
    var abruf = new RestClientAuthorizationCodeTokenResponseClient();
    abruf.setRestClient(RestClient.builder()
        .requestFactory(verbindung.anfragen())
        .configureMessageConverters(c -> c
            .addCustomConverter(new FormHttpMessageConverter())
            .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
        .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
        .build());
    return abruf;
  }

  // Wie die Voreinstellung von Spring (Signatur RS256, Ablauf, Aussteller, Empfänger), aber über unsere Verbindung.
  private JwtDecoderFactory<ClientRegistration> idTokenPruefung() {
    var decoder = new ConcurrentHashMap<String, JwtDecoder>();
    var claims = new ClaimTypeConverter(OidcIdTokenDecoderFactory.createDefaultClaimTypeConverters());
    return client -> decoder.computeIfAbsent(client.getRegistrationId(), k -> {
      var neu = NimbusJwtDecoder.withJwkSetUri(client.getProviderDetails().getJwkSetUri())
          .restOperations(new RestTemplate(verbindung.anfragen()))
          .build();
      neu.setClaimSetConverter(claims);
      neu.setJwtValidator(
          new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(), new OidcIdTokenValidator(client)));
      return neu;
    });
  }

  private static ObjectPostProcessor<OidcAuthorizationCodeAuthenticationProvider> mitDecoder(
      JwtDecoderFactory<ClientRegistration> decoder) {
    return new ObjectPostProcessor<>() {
      @Override
      public <O extends OidcAuthorizationCodeAuthenticationProvider> O postProcess(O anbieter) {
        anbieter.setJwtDecoderFactory(decoder);
        return anbieter;
      }
    };
  }
}
