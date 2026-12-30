package de.devcafe.tokenhandler.anmeldung;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Die Client-Registrierung der Library. Die Angaben des Identity Servers lädt sie erst beim ersten Login, nicht beim
 * Start: Dann muss er noch nicht erreichbar sein. Nur ein Erfolg wird behalten.
 *
 * <p>Sie ist bewusst keine Bean: Spring Boot legte sonst eine zweite Ablage für Tokens an.
 */
public class Registrierung implements ClientRegistrationRepository {

  public static final String KENNUNG = "token-handler";

  private final String issuer;
  private final String clientId;
  private final String clientSecret;
  private final String redirectUri;
  private final List<String> scopes;
  private final RestClient abruf;
  // Ohne Sperre: Gleichzeitige erste Logins laden höchstens doppelt, statt aufeinander zu warten.
  private volatile ClientRegistration geladen;

  public Registrierung(String issuer, String clientId, String clientSecret, String redirectUri, List<String> scopes,
      IdentityServerVerbindung verbindung) {
    this.issuer = issuer;
    this.clientId = clientId;
    this.clientSecret = clientSecret;
    this.redirectUri = redirectUri;
    this.scopes = scopes;
    this.abruf = RestClient.builder().requestFactory(verbindung.anfragen()).build();
  }

  @Override
  public ClientRegistration findByRegistrationId(String kennung) {
    if (!KENNUNG.equals(kennung)) {
      return null;
    }
    var bekannt = geladen;
    if (bekannt == null) {
      bekannt = lade();
      geladen = bekannt;
    }
    return bekannt;
  }

  private ClientRegistration lade() {
    Map<String, Object> angaben;
    try {
      var antwort = abruf.get()
          .uri(URI.create(issuer.replaceAll("/$", "") + "/.well-known/openid-configuration"))
          .retrieve()
          .toEntity(new ParameterizedTypeReference<Map<String, Object>>() {});
      // Auch eine Weiterleitung ist keine Antwort: Gefolgt wird ihr nicht.
      angaben = antwort.getStatusCode().is2xxSuccessful() ? antwort.getBody() : null;
    } catch (RestClientException e) {
      throw new IdentityServerNichtErreichbar("Identity Server nicht erreichbar");
    }
    if (angaben == null) {
      throw ungueltig();
    }
    pruefe(angaben, issuer);
    var nachweis = clientNachweis(angaben);
    try {
      return ClientRegistrations.fromOidcConfiguration(angaben)
          .registrationId(KENNUNG)
          .clientId(clientId)
          .clientSecret(clientSecret)
          .clientAuthenticationMethod(nachweis)
          .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
          // Genau die eingestellte Adresse, nie aus der Anfrage abgeleitet (REQ-025).
          .redirectUri(redirectUri)
          .scope(scopes)
          .userNameAttributeName("sub")
          // Der Name steht im ID Token; so entfällt ein Aufruf mit dem Access Token.
          .userInfoUri(null)
          .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
          .build();
    } catch (RuntimeException e) {
      throw ungueltig();
    }
  }

  /**
   * Der Aussteller muss zeichengenau der eingestellte sein, sonst bestimmte eine fremde Stelle die Endpunkte. Jeder
   * Endpunkt braucht HTTPS: Über sie gehen Code, Tokens und Client-Secret.
   */
  static void pruefe(Map<String, Object> angaben, String issuer) {
    if (!issuer.equals(angaben.get("issuer"))
        || !angaben.keySet().containsAll(List.of("authorization_endpoint", "token_endpoint", "jwks_uri"))
        || !angaben.entrySet().stream()
            .filter(a -> a.getKey().endsWith("_endpoint") || a.getKey().equals("jwks_uri"))
            .allMatch(a -> https(a.getValue()))) {
      throw ungueltig();
    }
  }

  /**
   * Der Client weist sich immer mit seinem Secret aus: bevorzugt mit Basic, sonst im Formular. Nie ohne Nachweis und mit
   * keinem anderen Verfahren. Ohne Angabe gilt laut OpenID Connect Discovery Basic.
   */
  private static ClientAuthenticationMethod clientNachweis(Map<String, Object> angaben) {
    var angebot = angaben.getOrDefault("token_endpoint_auth_methods_supported", List.of("client_secret_basic"));
    if (angebot instanceof List<?> verfahren) {
      for (var moeglich : List.of(ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
          ClientAuthenticationMethod.CLIENT_SECRET_POST)) {
        if (verfahren.contains(moeglich.getValue())) {
          return moeglich;
        }
      }
    }
    throw ungueltig();
  }

  private static boolean https(Object wert) {
    try {
      var adresse = new URI(String.valueOf(wert));
      return "https".equalsIgnoreCase(adresse.getScheme()) && adresse.getHost() != null;
    } catch (URISyntaxException e) {
      return false;
    }
  }

  private static IdentityServerNichtErreichbar ungueltig() {
    return new IdentityServerNichtErreichbar("Angaben des Identity Servers ungültig");
  }
}
