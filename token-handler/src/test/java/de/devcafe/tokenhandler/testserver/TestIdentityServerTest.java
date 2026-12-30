package de.devcafe.tokenhandler.testserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.jks.JksSslStoreBundle;
import org.springframework.boot.ssl.jks.JksSslStoreDetails;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;

/**
 * Prüft das Testhilfsmittel selbst. Die Zusicherungen vergleichen nie ganze Antworten mit Tokens, damit bei einem Fehler
 * keine Werte in der Testausgabe landen.
 */
class TestIdentityServerTest {

  private static final String RUECKADRESSE = "https://app.example.com/bff/callback";
  /** Kurz genug, damit Hänge-Tests schnell sind, lang genug für den ersten TLS-Aufbau auf einem belasteten Rechner. */
  private static final Duration KURZ = Duration.ofMillis(500);
  private static final Duration GEDULD = Duration.ofSeconds(10);

  private static final VerstellbareUhr UHR = new VerstellbareUhr();
  private static TestIdentityServer server;
  private static HttpClient client;

  @BeforeAll
  static void starte() {
    server = TestIdentityServer.starte(UHR);
    client = server.vertrauen().neuerHttpClient();
  }

  @AfterAll
  static void beende() {
    client.close();
    server.close();
  }

  @BeforeEach
  void zuruecksetzen() {
    server.zuruecksetzen();
    UHR.stelleZurueck();
  }

  @Test
  @DisplayName("REQ-027: Login mit PKCE liefert signiertes ID Token mit Nonce und Access Token für bestell-api")
  void anmeldungMitPkce() throws Exception {
    var anmeldung = new Anmeldung();
    var rueckleitung = server.anmelden(anmeldung.adresse());
    var parameter = parameter(rueckleitung);
    assertThat(rueckleitung.getHost() + rueckleitung.getPath()).isEqualTo("app.example.com/bff/callback");
    assertThat(anmeldung.state.equals(parameter.get("state"))).isTrue();

    var antwort = loeseEin(parameter.get("code"), anmeldung.verifier);

    assertThat(antwort.status).isEqualTo(200);
    var schluessel = (RSAKey) JWKSet.parse(hole(server.jwksAdresse()).body()).getKeys().getFirst();
    assertThat(schluessel.isPrivate()).isFalse();
    var id = SignedJWT.parse(antwort.text("id_token"));
    var access = SignedJWT.parse(antwort.text("access_token"));
    assertThat(id.verify(new RSASSAVerifier(schluessel))).isTrue();
    assertThat(access.verify(new RSASSAVerifier(schluessel))).isTrue();
    assertThat(id.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
    var ansprueche = id.getJWTClaimsSet();
    assertThat(ansprueche.getIssuer()).isEqualTo(server.issuer());
    assertThat(ansprueche.getAudience()).containsExactly(server.clientId());
    assertThat(ansprueche.getSubject()).isEqualTo("anna");
    assertThat(ansprueche.getStringClaim("name")).isEqualTo("Anna Beispiel");
    assertThat(ansprueche.getStringClaim("nonce")).isEqualTo(anmeldung.nonce);
    assertThat(access.getJWTClaimsSet().getAudience()).containsExactly("bestell-api");
    assertThat(server.codeEinloesungen()).isEqualTo(1);
    assertThat(server.protokoll()).filteredOn(a -> a.endpunkt() == Endpunkt.TOKEN).singleElement().satisfies(aufruf -> {
      assertThat(aufruf.nachweis()).isEqualTo(Aufruf.ClientNachweis.BASIC);
      assertThat(aufruf.status()).isEqualTo(200);
    });
  }

  @Test
  @DisplayName("REQ-027: Client-Nachweis im Formular wird ebenfalls angenommen")
  void clientNachweisImFormular() throws Exception {
    var anmeldung = new Anmeldung();
    var formular = codeFormular(code(anmeldung), anmeldung.verifier);
    formular.put("client_id", server.clientId());
    formular.put("client_secret", server.clientGeheimnis());

    assertThat(sende(server.tokenAdresse(), formular, null, GEDULD).status).isEqualTo(200);
    assertThat(server.protokoll()).last().extracting(Aufruf::nachweis).isEqualTo(Aufruf.ClientNachweis.FORMULAR);
  }

  @Test
  @DisplayName("REQ-027: falscher PKCE-Verifier wird abgelehnt und verbraucht den Code")
  void falscherVerifier() throws Exception {
    var anmeldung = new Anmeldung();
    var code = code(anmeldung);

    var antwort = loeseEin(code, zufall());

    assertThat(antwort.status).isEqualTo(400);
    assertThat(antwort.text("error")).isEqualTo("invalid_grant");
    assertThat(loeseEin(code, anmeldung.verifier).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: falsches Client-Secret wird mit 401 abgelehnt")
  void falschesClientSecret() throws Exception {
    var anmeldung = new Anmeldung();
    var code = code(anmeldung);

    var antwort = sende(server.tokenAdresse(), codeFormular(code, anmeldung.verifier), basic(zufall()), GEDULD);

    assertThat(antwort.status).isEqualTo(401);
    assertThat(antwort.text("error")).isEqualTo("invalid_client");
    var ohne = sende(server.tokenAdresse(), codeFormular(code, anmeldung.verifier), null, GEDULD);
    assertThat(ohne.status).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-027: falsche Rückgabeadresse, fehlendes PKCE und fehlende Nonce werden bei der Autorisierung abgelehnt")
  void falscheAutorisierungsanfrage() throws Exception {
    var fremd = new Anmeldung().mit("redirect_uri", RUECKADRESSE + "/anders");
    var antwort = hole(fremd.adresse());
    assertThat(antwort.statusCode()).isEqualTo(400);
    assertThat(antwort.headers().firstValue("Location")).isEmpty();

    var ohnePkce = new Anmeldung().mit("code_challenge_method", "plain");
    var abgelehnt = parameter(server.anmelden(ohnePkce.adresse()));
    assertThat(abgelehnt.get("error")).isEqualTo("invalid_request");
    assertThat(ohnePkce.state.equals(abgelehnt.get("state"))).isTrue();
    assertThat(abgelehnt.containsKey("code")).isFalse();
    var ohneNonce = parameter(server.anmelden(new Anmeldung().mit("nonce", "").adresse()));
    assertThat(ohneNonce.get("error")).isEqualTo("invalid_request");
    var ohneOpenid = parameter(server.anmelden(new Anmeldung().mit("scope", "profile").adresse()));
    assertThat(ohneOpenid.get("error")).isEqualTo("invalid_scope");

    var falschEingeloest = new Anmeldung();
    var formular = codeFormular(code(falschEingeloest), falschEingeloest.verifier);
    formular.put("redirect_uri", RUECKADRESSE + "/anders");
    assertThat(sende(server.tokenAdresse(), formular, basic(), GEDULD).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: ein benutzter Code wird abgelehnt und beendet die daraus entstandene Anmeldung")
  void benutzterCode() throws Exception {
    var anmeldung = new Anmeldung();
    var code = code(anmeldung);
    var erste = loeseEin(code, anmeldung.verifier);

    var zweite = loeseEin(code, anmeldung.verifier);

    assertThat(zweite.status).isEqualTo(400);
    assertThat(erneuere(erste.text("refresh_token")).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: ein abgelaufener Code wird abgelehnt")
  void abgelaufenerCode() throws Exception {
    var anmeldung = new Anmeldung();
    var code = code(anmeldung);
    UHR.stelleVor(Duration.ofMinutes(2));

    assertThat(loeseEin(code, anmeldung.verifier).status).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-027: Fehlerantwort des Identity Servers bei der Autorisierung ist einstellbar")
  void fehlerantwortBeiAutorisierung() {
    server.stoere(Endpunkt.AUTORISIERUNG, Stoerung.ablehnung("access_denied"));
    var anmeldung = new Anmeldung();

    var antwort = parameter(server.anmelden(anmeldung.adresse()));

    assertThat(antwort.get("error")).isEqualTo("access_denied");
    assertThat(anmeldung.state.equals(antwort.get("state"))).isTrue();
    assertThat(antwort.containsKey("code")).isFalse();
  }

  @Test
  @DisplayName("REQ-038: Rotation liefert ein neues Refresh Token, das alte gilt nicht mehr und beendet die Anmeldung")
  void rotation() throws Exception {
    var erstes = angemeldet().text("refresh_token");

    var antwort = erneuere(erstes);
    assertThat(antwort.status).isEqualTo(200);
    var zweites = antwort.text("refresh_token");
    assertThat(zweites.equals(erstes)).isFalse();
    assertThat(SignedJWT.parse(antwort.text("id_token")).getJWTClaimsSet().getClaim("nonce")).isNull();

    assertThat(erneuere(erstes).text("error")).isEqualTo("invalid_grant");
    assertThat(erneuere(zweites).text("error")).isEqualTo("invalid_grant");
    assertThat(server.refreshAufrufe()).isEqualTo(3);
    assertThat(server.gueltigeRefreshTokens()).isZero();
    assertThat(server.protokoll()).filteredOn(a -> "refresh_token".equals(a.grantTyp()))
        .extracting(Aufruf::refreshTokenNummer).containsExactly(1, 1, 2);
  }

  @Test
  @DisplayName("REQ-038: ohne Rotation bleibt das Refresh Token gültig und es kommt kein neues")
  void ohneRotation() throws Exception {
    server.setzeRotation(false);
    var token = angemeldet().text("refresh_token");

    var erste = erneuere(token);
    var zweite = erneuere(token);

    assertThat(erste.status).isEqualTo(200);
    assertThat(erste.werte.containsKey("refresh_token")).isFalse();
    assertThat(zweite.status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-038: Laufzeit des Access Token ist einstellbar und folgt der gestellten Uhr")
  void laufzeit() throws Exception {
    server.setzeAccessTokenLaufzeit(Duration.ofSeconds(15));

    var antwort = angemeldet();

    assertThat(((Number) antwort.werte.get("expires_in")).intValue()).isEqualTo(15);
    var ansprueche = SignedJWT.parse(antwort.text("access_token")).getJWTClaimsSet();
    assertThat(ansprueche.getExpirationTime().toInstant()).isEqualTo(UHR.instant().plusSeconds(15));
  }

  @Test
  @DisplayName("REQ-039: parallele Refresh-Aufrufe werden gezählt, während der Server sie anhält")
  void zaehltParalleleAufrufe() throws Exception {
    server.setzeRotation(false);
    var token = angemeldet().text("refresh_token");
    var halt = server.halteAn(Endpunkt.TOKEN);
    var laufend = new ArrayList<java.util.concurrent.CompletableFuture<HttpResponse<String>>>();
    for (var i = 0; i < 10; i++) {
      laufend.add(client.sendAsync(anfrage(server.tokenAdresse(), refreshFormular(token), basic(), GEDULD),
          BodyHandlers.ofString()));
    }

    assertThat(halt.warteAufAnfragen(10, GEDULD)).isTrue();
    assertThat(server.refreshAufrufe()).isEqualTo(10);
    assertThat(laufend).noneMatch(f -> f.isDone());
    halt.gibFrei();

    for (var f : laufend) {
      assertThat(f.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    }
  }

  @Test
  @DisplayName("REQ-040: eine eingestellte Ablehnung liefert invalid_grant, danach geht es wieder")
  void ablehnung() throws Exception {
    var token = angemeldet().text("refresh_token");
    server.stoere(Endpunkt.TOKEN, Stoerung.ablehnung("invalid_grant"));

    var abgelehnt = erneuere(token);
    assertThat(abgelehnt.status).isEqualTo(400);
    assertThat(abgelehnt.text("error")).isEqualTo("invalid_grant");

    server.entstoere(Endpunkt.TOKEN);
    assertThat(erneuere(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-040: verworfene und abgelaufene Refresh Tokens werden abgelehnt")
  void verworfenUndAbgelaufen() throws Exception {
    var verworfen = angemeldet().text("refresh_token");
    server.verwerfeRefreshTokens();
    assertThat(erneuere(verworfen).text("error")).isEqualTo("invalid_grant");

    var alt = angemeldet().text("refresh_token");
    UHR.stelleVor(Duration.ofHours(11));
    assertThat(erneuere(alt).text("error")).isEqualTo("invalid_grant");
  }

  @Test
  @DisplayName("REQ-041: ein hängender Token-Endpunkt führt zum Zeitlimit beim Client, andere Endpunkte antworten weiter")
  void haengen() throws Exception {
    var token = angemeldet().text("refresh_token");
    var halt = server.halteAn(Endpunkt.TOKEN);

    assertThatThrownBy(() -> sende(server.tokenAdresse(), refreshFormular(token), basic(), KURZ))
        .isInstanceOf(HttpTimeoutException.class);

    assertThat(halt.warteAufAnfragen(1, GEDULD)).isTrue();
    assertThat(server.refreshAufrufe()).isEqualTo(1);
    assertThat(hole(server.jwksAdresse()).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: Serverfehler und Verbindungsabbruch sind einstellbar")
  void serverfehlerUndAbbruch() throws Exception {
    var token = angemeldet().text("refresh_token");
    server.stoere(Endpunkt.TOKEN, Stoerung.serverfehler(503));
    assertThat(erneuere(token).status).isEqualTo(503);

    server.stoere(Endpunkt.TOKEN, Stoerung.verbindungsabbruch());
    assertThatThrownBy(() -> erneuere(token)).isInstanceOf(IOException.class)
        .isNotInstanceOf(HttpTimeoutException.class);

    server.entstoere(Endpunkt.TOKEN);
    assertThat(erneuere(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: der Server lässt sich stoppen und auf demselben Port wieder starten")
  void stoppenUndWiederStarten() throws Exception {
    var token = angemeldet().text("refresh_token");
    var vorher = server.issuer();

    server.stoppe();
    try (var frisch = server.vertrauen().neuerHttpClient()) {
      assertThatThrownBy(() -> frisch.send(HttpRequest.newBuilder(server.jwksAdresse()).timeout(GEDULD).build(),
          BodyHandlers.ofString())).isInstanceOf(IOException.class);
    }
    server.starteWieder();

    assertThat(server.issuer()).isEqualTo(vorher);
    assertThat(erneuere(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-042: ein widerrufenes Refresh Token wird abgelehnt")
  void widerruf() throws Exception {
    var token = angemeldet().text("refresh_token");

    var antwort = sende(server.widerrufAdresse(), new LinkedHashMap<>(Map.of("token", token)), basic(), GEDULD);

    assertThat(antwort.status).isEqualTo(200);
    assertThat(server.widerrufAufrufe()).isEqualTo(1);
    assertThat(server.gueltigeRefreshTokens()).isZero();
    assertThat(erneuere(token).text("error")).isEqualTo("invalid_grant");
    var unbekannt = sende(server.widerrufAdresse(), new LinkedHashMap<>(Map.of("token", zufall())), basic(), GEDULD);
    assertThat(unbekannt.status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-042: Widerruf ohne gültigen Client-Nachweis wird abgelehnt und wirkt nicht")
  void widerrufOhneNachweis() throws Exception {
    var token = angemeldet().text("refresh_token");

    var antwort = sende(server.widerrufAdresse(), new LinkedHashMap<>(Map.of("token", token)), basic(zufall()), GEDULD);

    assertThat(antwort.status).isEqualTo(401);
    assertThat(erneuere(token).status).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-043: ein gestörter Widerruf wird gezählt und lässt das Token gültig")
  void widerrufGestoert() throws Exception {
    var token = angemeldet().text("refresh_token");
    server.stoere(Endpunkt.WIDERRUF, Stoerung.serverfehler(500));
    var formular = new LinkedHashMap<>(Map.of("token", token));

    assertThat(sende(server.widerrufAdresse(), formular, basic(), GEDULD).status).isEqualTo(500);
    server.halteAn(Endpunkt.WIDERRUF);
    assertThatThrownBy(() -> sende(server.widerrufAdresse(), formular, basic(), KURZ))
        .isInstanceOf(HttpTimeoutException.class);

    assertThat(server.widerrufAufrufe()).isEqualTo(2);
    assertThat(server.gueltigeRefreshTokens()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: Discovery passt zum Aussteller und wird von Spring Security gelesen")
  void discovery() throws Exception {
    try (var standard = server.vertrauen().alsStandardVertrauen()) {
      var registrierung = ClientRegistrations.fromIssuerLocation(server.issuer())
          .clientId(server.clientId()).clientSecret(server.clientGeheimnis()).build();

      var anbieter = registrierung.getProviderDetails();
      assertThat(anbieter.getIssuerUri()).isEqualTo(server.issuer());
      assertThat(anbieter.getAuthorizationUri()).isEqualTo(server.autorisierungsAdresse().toString());
      assertThat(anbieter.getTokenUri()).isEqualTo(server.tokenAdresse().toString());
      assertThat(anbieter.getJwkSetUri()).isEqualTo(server.jwksAdresse().toString());
      assertThat(anbieter.getConfigurationMetadata())
          .containsEntry("revocation_endpoint", server.widerrufAdresse().toString())
          .containsEntry("end_session_endpoint", server.abmeldeAdresse().toString());
    }
  }

  @Test
  @DisplayName("REQ-041: ohne den Truststore scheitert der TLS-Aufbau")
  void ohneTruststore() {
    try (var fremd = HttpClient.newHttpClient()) {
      var anfrage = HttpRequest.newBuilder(server.jwksAdresse()).timeout(GEDULD).build();

      assertThatThrownBy(() -> fremd.send(anfrage, BodyHandlers.ofString()))
          .isInstanceOf(SSLHandshakeException.class);
    }
    assertThat(server.aufrufe(Endpunkt.SCHLUESSEL)).isZero();
  }

  @Test
  @DisplayName("REQ-041: ein Spring-SSL-Bundle mit dem Truststore vertraut genau diesem Server, ohne die JVM zu ändern")
  void sslBundle() throws Exception {
    var vertrauen = server.vertrauen();
    var eigenschaften = vertrauen.springEigenschaften("idp");
    var praefix = "spring.ssl.bundle.jks.idp.truststore.";
    var bundle = SslBundle.of(new JksSslStoreBundle(null, new JksSslStoreDetails(eigenschaften.get(praefix + "type"),
        null, eigenschaften.get(praefix + "location"), eigenschaften.get(praefix + "password"))));

    try (var mitBundle = HttpClient.newBuilder().sslContext(bundle.createSslContext()).build()) {
      var antwort = mitBundle.send(HttpRequest.newBuilder(server.jwksAdresse()).timeout(GEDULD).build(),
          BodyHandlers.ofString());
      assertThat(antwort.statusCode()).isEqualTo(200);
    }
    assertThat(vertrauen.zertifikatPem()).startsWith("-----BEGIN CERTIFICATE-----");
  }

  @Test
  @DisplayName("REQ-039: zurücksetzen löscht Zähler, Störungen, Tokens und Einstellungen")
  void setztZurueck() throws Exception {
    var token = angemeldet().text("refresh_token");
    server.stoere(Endpunkt.TOKEN, Stoerung.serverfehler(500));
    server.setzeBenutzer("ben", "Ben Muster");
    erneuere(token);

    server.zuruecksetzen();

    assertThat(server.refreshAufrufe()).isZero();
    assertThat(server.protokoll()).isEmpty();
    assertThat(server.geheimeWerte()).hasSize(1);
    assertThat(erneuere(token).status).isEqualTo(400);
    var id = SignedJWT.parse(angemeldet().text("id_token")).getJWTClaimsSet();
    assertThat(id.getSubject()).isEqualTo("anna");
  }

  @Test
  @DisplayName("REQ-039: zurücksetzen wartet auf laufende Anfragen, damit keine Reste im nächsten Test landen")
  void zuruecksetzenWartetAufLaufendeAnfragen() throws Exception {
    var vorDemEintrag = new CountDownLatch(1);
    var weiter = new CountDownLatch(1);
    var halt = server.halteAn(Endpunkt.TOKEN);
    server.vorDemProtokollieren = () -> {
      vorDemEintrag.countDown();
      try {
        weiter.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    };
    var angehalten = client.sendAsync(anfrage(server.tokenAdresse(), refreshFormular(zufall()), basic(), GEDULD),
        BodyHandlers.ofString());
    assertThat(halt.warteAufAnfragen(1, GEDULD)).isTrue();

    var ruecksetzer = new Thread(server::zuruecksetzen);
    ruecksetzer.start();
    assertThat(vorDemEintrag.await(10, TimeUnit.SECONDS)).isTrue();
    // Weiter erst, wenn das Zurücksetzen wartet (oder, falls es nicht wartet, schon fertig ist).
    while (ruecksetzer.getState() != Thread.State.WAITING && ruecksetzer.getState() != Thread.State.TERMINATED) {
      Thread.onSpinWait();
    }
    weiter.countDown();
    ruecksetzer.join(GEDULD);
    angehalten.handle((antwort, fehler) -> antwort).get(10, TimeUnit.SECONDS);
    server.vorDemProtokollieren = () -> {};

    assertThat(server.protokoll()).isEmpty();
    assertThat(server.refreshAufrufe()).isZero();
  }

  @Test
  @DisplayName("REQ-041: close beendet auch hängende Anfragen und lässt keine Threads und Dateien zurück")
  void schliessenRaeumtAuf() throws Exception {
    var eigener = TestIdentityServer.starte();
    var halt = eigener.halteAn(Endpunkt.SCHLUESSEL);
    var truststore = eigener.vertrauen().truststore();
    var fehler = new AtomicReference<Throwable>();
    try (var eigenerClient = eigener.vertrauen().neuerHttpClient()) {
      var laufend = eigenerClient.sendAsync(HttpRequest.newBuilder(eigener.jwksAdresse()).timeout(GEDULD).build(),
          BodyHandlers.ofString()).whenComplete((antwort, ursache) -> fehler.set(ursache));
      assertThat(halt.warteAufAnfragen(1, GEDULD)).isTrue();

      eigener.close();

      assertThat(laufend.handle((antwort, ursache) -> ursache != null).get(10, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(truststore).doesNotExist();
    assertThat(eigener.laufendeThreads()).isZero();
  }

  // --- Hilfen -------------------------------------------------------------------------------------------------------

  private record Antwort(int status, Map<String, Object> werte) {
    String text(String name) {
      return (String) werte.get(name);
    }

    /** Ohne Werte, weil AssertJ das Objekt bei Fehlern ausgeben kann. */
    @Override
    public String toString() {
      return "Antwort[status=" + status + "]";
    }
  }

  private static final class Anmeldung {
    final String verifier = zufall();
    final String state = zufall();
    final String nonce = zufall();
    private final Map<String, String> anfrage = new LinkedHashMap<>();

    Anmeldung() {
      anfrage.put("response_type", "code");
      anfrage.put("client_id", server.clientId());
      anfrage.put("redirect_uri", RUECKADRESSE);
      anfrage.put("scope", "openid profile");
      anfrage.put("state", state);
      anfrage.put("nonce", nonce);
      anfrage.put("code_challenge", sha256(verifier));
      anfrage.put("code_challenge_method", "S256");
    }

    Anmeldung mit(String name, String wert) {
      anfrage.put(name, wert);
      return this;
    }

    URI adresse() {
      return URI.create(server.autorisierungsAdresse() + "?" + kodiert(anfrage));
    }
  }

  private static String code(Anmeldung anmeldung) {
    return parameter(server.anmelden(anmeldung.adresse())).get("code");
  }

  private static Antwort angemeldet() throws Exception {
    var anmeldung = new Anmeldung();
    var antwort = loeseEin(code(anmeldung), anmeldung.verifier);
    assertThat(antwort.status).isEqualTo(200);
    return antwort;
  }

  private static Map<String, String> codeFormular(String code, String verifier) {
    return new LinkedHashMap<>(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", RUECKADRESSE,
        "code_verifier", verifier));
  }

  private static Map<String, String> refreshFormular(String token) {
    return new LinkedHashMap<>(Map.of("grant_type", "refresh_token", "refresh_token", token));
  }

  private static Antwort loeseEin(String code, String verifier) throws Exception {
    return sende(server.tokenAdresse(), codeFormular(code, verifier), basic(), GEDULD);
  }

  private static Antwort erneuere(String token) throws Exception {
    return sende(server.tokenAdresse(), refreshFormular(token), basic(), GEDULD);
  }

  private static String basic() {
    return basic(server.clientGeheimnis());
  }

  private static String basic(String geheimnis) {
    return "Basic " + Base64.getEncoder()
        .encodeToString((server.clientId() + ":" + geheimnis).getBytes(StandardCharsets.UTF_8));
  }

  private static HttpRequest anfrage(URI adresse, Map<String, String> formular, String nachweis, Duration limit) {
    var anfrage = HttpRequest.newBuilder(adresse).timeout(limit)
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(kodiert(formular)));
    if (nachweis != null) {
      anfrage.header("Authorization", nachweis);
    }
    return anfrage.build();
  }

  private static Antwort sende(URI adresse, Map<String, String> formular, String nachweis, Duration limit)
      throws Exception {
    var antwort = client.send(anfrage(adresse, formular, nachweis, limit), BodyHandlers.ofString());
    var text = antwort.body();
    return new Antwort(antwort.statusCode(), text.isEmpty() ? new HashMap<>() : JSONObjectUtils.parse(text));
  }

  private static HttpResponse<String> hole(URI adresse) throws Exception {
    return client.send(HttpRequest.newBuilder(adresse).timeout(GEDULD).build(), BodyHandlers.ofString());
  }

  private static String kodiert(Map<String, String> werte) {
    return werte.entrySet().stream()
        .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  private static Map<String, String> parameter(URI adresse) {
    var werte = new HashMap<String, String>();
    for (var paar : adresse.getRawQuery().split("&")) {
      var teile = paar.split("=", 2);
      werte.put(teile[0], URLDecoder.decode(teile[1], StandardCharsets.UTF_8));
    }
    return werte;
  }

  private static String zufall() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String sha256(String text) {
    try {
      return Base64.getUrlEncoder().withoutPadding()
          .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static final class VerstellbareUhr extends Clock {
    private static final Instant START = Instant.parse("2026-12-30T12:00:00Z");
    private volatile Instant jetzt = START;

    void stelleVor(Duration dauer) {
      jetzt = jetzt.plus(dauer);
    }

    void stelleZurueck() {
      jetzt = START;
    }

    @Override
    public Instant instant() {
      return jetzt;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
