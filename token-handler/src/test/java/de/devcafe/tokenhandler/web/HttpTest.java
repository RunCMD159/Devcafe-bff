package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.SitzungsAblage;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;

/** Echtes HTTP gegen die gestartete Testanwendung; Sessions entstehen über den internen Dienst. */
abstract class HttpTest {

  static final String NAME = "Erika Erfunden";

  /** Erfundene Werte, bei jedem Lauf neu: Nach ihnen wird in Logs und Antworten gesucht. */
  static final String ACCESS = zufall();
  static final String REFRESH = zufall();
  static final String ID_TOKEN = zufall();

  @LocalServerPort
  int port;

  @Autowired
  Sitzungen sitzungen;

  @Autowired
  SitzungsAblage ablage;

  @Autowired
  Testanwendung.Stelluhr uhr;

  @Autowired
  Testanwendung.Ziele ziele;

  private HttpClient browser;

  @BeforeEach
  void oeffne() {
    browser = HttpClient.newHttpClient();
    ziele.angekommen.set(0);
  }

  @AfterEach
  void schliesse() {
    browser.close();
  }

  static String zufall() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  String anmelden() {
    var registrierung = ClientRegistration.withRegistrationId("test").clientId("kunde")
        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
        .tokenUri("https://login.example.com/token").build();
    var jetzt = Instant.parse("2026-12-30T08:00:00Z");
    var client = new OAuth2AuthorizedClient(registrierung, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, ACCESS, jetzt, jetzt.plusSeconds(60),
            Set.of("openid")),
        new OAuth2RefreshToken(REFRESH, jetzt));
    return sitzungen.anlegen(client, ID_TOKEN, NAME);
  }

  /**
   * @param kennung Wert des Session-Cookies oder {@code null} für keines
   * @param kopf weitere Header als Paare aus Name und Wert
   */
  HttpResponse<String> sende(String methode, String pfad, String kennung, String... kopf)
      throws IOException, InterruptedException {
    var anfrage = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pfad))
        .method(methode, HttpRequest.BodyPublishers.noBody());
    if (kennung != null) {
      anfrage.header("Cookie", "__Host-session=" + kennung);
    }
    if (kopf.length > 0) {
      anfrage.headers(kopf);
    }
    var antwort = browser.send(anfrage.build(), HttpResponse.BodyHandlers.ofString());
    // Die Library benutzt nie eine HttpSession (ADR 0002).
    assertThat(antwort.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("JSESSIONID"));
    return antwort;
  }

  /** Wie der Client: mit Pflicht-Header. */
  HttpResponse<String> mitKopf(String methode, String pfad, String kennung) throws IOException, InterruptedException {
    return sende(methode, pfad, kennung, "X-CSRF", "1");
  }
}
