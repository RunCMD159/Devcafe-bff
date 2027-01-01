package de.devcafe.tokenhandler.anmeldung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

class AnmeldungTest {

  private static final String ISSUER = "https://login.example.com/realms/devcafe";

  private static Map<String, Object> angaben() {
    return new HashMap<>(Map.of("issuer", ISSUER, "authorization_endpoint", ISSUER + "/auth", "token_endpoint",
        ISSUER + "/token", "jwks_uri", ISSUER + "/certs", "revocation_endpoint", ISSUER + "/revoke"));
  }

  @Test
  @DisplayName("REQ-025: Stimmige Angaben des Identity Servers werden angenommen")
  void stimmig() {
    Registrierung.pruefe(angaben(), ISSUER);
  }

  @ParameterizedTest
  @CsvSource({
      "issuer,https://login.example.com/realms/anderer", "issuer,https://login.example.com/realms/devcafe/",
      "authorization_endpoint,http://login.example.com/auth", "token_endpoint,http://login.example.com/token",
      "jwks_uri,http://login.example.com/certs", "revocation_endpoint,http://login.example.com/revoke",
      "end_session_endpoint,/logout", "token_endpoint,", "jwks_uri,", "authorization_endpoint,"})
  @DisplayName("REQ-025: Ein fremder Aussteller, ein fehlender oder ein Endpunkt ohne HTTPS wird abgelehnt")
  void unstimmig(String name, String wert) {
    var angaben = angaben();
    if (wert == null) {
      angaben.remove(name);
    } else {
      angaben.put(name, wert);
    }

    assertThatThrownBy(() -> Registrierung.pruefe(angaben, ISSUER))
        .isInstanceOf(IdentityServerNichtErreichbar.class);
  }

  @Test
  @DisplayName("REQ-025: Meldet der geladene Identity Server einen anderen Aussteller, beginnt kein Login")
  void andererAussteller() {
    try (var idp = TestIdentityServer.starte()) {
      var verbindung = new IdentityServerVerbindung(idp.vertrauen().sslContext());
      // Derselbe Server unter anderem Namen: Er nennt sich selbst weiter 127.0.0.1.
      var registrierung = new Registrierung(idp.issuer().replace("127.0.0.1", "localhost"), idp.clientId(),
          "nur-im-test", "https://app.example.com/bff/callback", List.of("openid"), verbindung);

      assertThatThrownBy(() -> registrierung.findByRegistrationId(Registrierung.KENNUNG))
          .isInstanceOf(IdentityServerNichtErreichbar.class).hasMessageContaining("ungültig");
    }
  }

  @ParameterizedTest
  @CsvSource(value = {"Erika Erfunden,erika,Erika Erfunden", "NULL,erika,erika", "' ',erika,erika", "NULL,NULL,sub-7"},
      nullValues = "NULL")
  @DisplayName("REQ-031: Anzeigename ist name, sonst preferred_username, sonst subject")
  void anzeigename(String name, String benutzer, String erwartet) {
    var werte = new HashMap<String, Object>(Map.of("sub", "sub-7"));
    if (name != null) {
      werte.put("name", name);
    }
    if (benutzer != null) {
      werte.put("preferred_username", benutzer);
    }
    var token = new OidcIdToken("x", Instant.EPOCH, Instant.EPOCH.plusSeconds(1), werte);

    assertThat(LoginErfolg.anzeigename(new DefaultOidcUser(List.of(), token))).isEqualTo(erwartet);
  }
}
