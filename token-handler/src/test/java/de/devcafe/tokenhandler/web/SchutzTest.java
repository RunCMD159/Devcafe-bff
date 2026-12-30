package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://login.example.com/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=nur-im-test",
        "token-handler.redirect-uri=https://app.example.com/bff/callback"})
@ExtendWith(OutputCaptureExtension.class)
class SchutzTest extends HttpTest {

  private static void istProblem(HttpResponse<String> antwort, int status) {
    assertThat(antwort.statusCode()).isEqualTo(status);
    assertThat(antwort.headers().firstValue("Content-Type")).hasValueSatisfying(
        t -> assertThat(t).startsWith("application/problem+json"));
    // Nur Titel und Status, keine Interna.
    assertThat(antwort.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
  }

  private static void nichtZwischenspeicherbar(HttpResponse<?> antwort) {
    assertThat(antwort.headers().allValues("Cache-Control")).singleElement().asString().contains("no-store");
  }

  // --- CSRF-Header (REQ-034) ----------------------------------------------------------------------------------------

  @ParameterizedTest
  @CsvSource({
      "GET,/api/bestellungen", "POST,/api/bestellungen", "PUT,/api/bestellungen", "PATCH,/api/bestellungen",
      "DELETE,/api/bestellungen", "OPTIONS,/api/bestellungen", "GET,/bff/user", "POST,/bff/logout",
      "GET,/bff/unbekannt", "GET,/api"})
  @DisplayName("REQ-034: Mit Session, aber ohne Header X-CSRF antwortet jede Methode mit 403")
  void ohneKopf(String methode, String pfad) throws Exception {
    var antwort = sende(methode, pfad, anmelden());

    istProblem(antwort, 403);
    nichtZwischenspeicherbar(antwort);
    assertThat(antwort.headers().firstValue("Set-Cookie")).isEmpty();
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: HEAD ohne Header X-CSRF wird ebenfalls abgewiesen")
  void kopfAnfrage() throws Exception {
    assertThat(sende("HEAD", "/api/bestellungen", anmelden()).statusCode()).isEqualTo(403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "true", "11", ""})
  @DisplayName("REQ-034: Ein anderer Wert als 1 wird abgewiesen")
  void falscherWert(String wert) throws Exception {
    var kennung = anmelden();

    istProblem(sende("GET", "/api/bestellungen", kennung, "X-CSRF", wert), 403);
    istProblem(sende("GET", "/bff/user", kennung, "X-CSRF", wert), 403);
    istProblem(sende("POST", "/bff/logout", kennung, "X-CSRF", wert), 403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: Ein doppelter Header mit abweichendem Wert wird abgewiesen")
  void doppelterKopf() throws Exception {
    istProblem(sende("GET", "/api/bestellungen", anmelden(), "X-CSRF", "1", "X-CSRF", "0"), 403);
  }

  @Test
  @DisplayName("REQ-034: Ein Method-Override umgeht die Prüfung nicht")
  void methodOverride() throws Exception {
    istProblem(sende("POST", "/api/bestellungen", anmelden(), "X-HTTP-Method-Override", "GET",
        "Content-Type", "application/x-www-form-urlencoded"), 403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @ParameterizedTest
  @CsvSource({
      "https://boese.example.org,/api/bestellungen", "https://gegenbeispiel.example.com,/api/bestellungen",
      "https://gegenbeispiel.example.com,/bff/user", "https://gegenbeispiel.example.com,/bff/logout",
      "https://gegenbeispiel.example.com,/bff/login", "https://gegenbeispiel.example.com,/eigen"})
  @DisplayName("REQ-034: Ein CORS-Preflight fremder Origins erhält keine Freigabe, auch nicht von Nachbar-Subdomains")
  void preflight(String origin, String pfad) throws Exception {
    for (var kennung : new String[] {null, anmelden()}) {
      var antwort = sende("OPTIONS", pfad, kennung, "Origin", origin, "Access-Control-Request-Method", "POST",
          "Access-Control-Request-Headers", "x-csrf");

      assertThat(antwort.statusCode()).isBetween(401, 404);
      assertThat(antwort.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
    }
    assertThat(ziele.angekommen).hasValue(0);
  }

  // --- Session und Reihenfolge (REQ-033, REQ-030, REQ-031) ----------------------------------------------------------

  @ParameterizedTest
  @CsvSource({"GET,/api/bestellungen", "POST,/api/bestellungen", "GET,/api/unbekannt", "GET,/bff/user",
      "POST,/bff/logout", "OPTIONS,/api/bestellungen", "POST,/bff/login", "POST,/bff/callback"})
  @DisplayName("REQ-033: Ohne Session antwortet jede Anfrage mit 401, mit und ohne Header, ohne Set-Cookie")
  void ohneSession(String methode, String pfad) throws Exception {
    for (var antwort : java.util.List.of(sende(methode, pfad, null), mitKopf(methode, pfad, null))) {
      istProblem(antwort, 401);
      nichtZwischenspeicherbar(antwort);
      assertThat(antwort.headers().firstValue("Set-Cookie")).isEmpty();
    }
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-033: Erst Session, dann Header, zuletzt das Ziel")
  void reihenfolge() throws Exception {
    var kennung = anmelden();

    istProblem(sende("GET", "/api/unbekannt", null), 401);
    istProblem(sende("GET", "/api/unbekannt", kennung), 403);
    var unbekannt = mitKopf("GET", "/api/unbekannt", kennung);
    assertThat(unbekannt.statusCode()).isEqualTo(404);
    nichtZwischenspeicherbar(unbekannt);
  }

  @Test
  @DisplayName("REQ-033: Mit Session und Header erreicht die Anfrage das Ziel")
  void erlaubt() throws Exception {
    var antwort = mitKopf("GET", "/api/bestellungen", anmelden());

    assertThat(antwort.statusCode()).isEqualTo(200);
    nichtZwischenspeicherbar(antwort);
    assertThat(antwort.headers().firstValue("Set-Cookie")).isEmpty();
    assertThat(ziele.angekommen).hasValue(1);
  }

  @Test
  @DisplayName("REQ-033: Späterer Code der Anfrage erhält die Session aus dem Sicherheitskontext")
  void sitzungImKontext() throws Exception {
    assertThat(mitKopf("GET", "/api/wer", anmelden()).body()).isEqualTo(NAME);
    istProblem(mitKopf("GET", "/api/wer", null), 401);
  }

  @Test
  @DisplayName("REQ-033: Auch eine asynchron beantwortete Anfrage behält ihre Anmeldung")
  void asynchron() throws Exception {
    var antwort = mitKopf("GET", "/api/spaeter", anmelden());

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.body()).isEqualTo("da");
    nichtZwischenspeicherbar(antwort);
  }

  @Test
  @DisplayName("REQ-031: GET /bff/user liefert nur den Anzeigenamen")
  void benutzer() throws Exception {
    var antwort = mitKopf("GET", "/bff/user", anmelden());

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.body()).isEqualTo("{\"anzeigename\":\"" + NAME + "\"}");
    nichtZwischenspeicherbar(antwort);
  }

  @Test
  @DisplayName("REQ-031: Eine unbekannte Kennung ergibt 401 und löscht das Session-Cookie")
  void unbekannteKennung() throws Exception {
    var antwort = mitKopf("GET", "/bff/user", zufall());

    istProblem(antwort, 401);
    assertThat(antwort.headers().allValues("Set-Cookie")).singleElement().asString()
        .startsWith("__Host-session=;").contains("Max-Age=0", "Secure", "HttpOnly", "Path=/", "SameSite=Strict");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/bestellungen", "/bff/user"})
  @DisplayName("REQ-030: Nach Ablauf der Inaktivität ergibt eine Anfrage 401 und löscht das Cookie")
  void inaktiv(String pfad) throws Exception {
    var kennung = anmelden();
    uhr.vor(Duration.ofMinutes(30));

    var antwort = mitKopf("GET", pfad, kennung);

    istProblem(antwort, 401);
    assertThat(antwort.headers().allValues("Set-Cookie")).singleElement().asString().contains("Max-Age=0");
    assertThat(ablage.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Nach der Höchstdauer ergibt auch eine benutzte Session 401")
  void hoechstdauer() throws Exception {
    var kennung = anmelden();
    for (var i = 0; i < 23; i++) {
      uhr.vor(Duration.ofMinutes(20));
      assertThat(mitKopf("GET", "/bff/user", kennung).statusCode()).isEqualTo(200);
    }
    uhr.vor(Duration.ofMinutes(20));

    istProblem(mitKopf("GET", "/bff/user", kennung), 401);
  }

  @Test
  @DisplayName("REQ-030: Eine abgewiesene Anfrage ohne Header zählt nicht als Aktivität")
  void abgewiesenIstKeineAktivitaet() throws Exception {
    var kennung = anmelden();
    uhr.vor(Duration.ofMinutes(29));
    istProblem(sende("GET", "/api/bestellungen", kennung), 403);
    uhr.vor(Duration.ofMinutes(1));

    istProblem(mitKopf("GET", "/bff/user", kennung), 401);
  }

  // --- Ausnahmen und Pfade ------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/bff/login", "/bff/callback?code=x&state=y"})
  @DisplayName("REQ-033: Login und Callback verlangen weder Session noch Header")
  void loginUndCallbackAusgenommen(String pfad) throws Exception {
    // Die Endpunkte selbst folgen mit T-030; bis dahin gibt es dort nichts.
    var antwort = sende("GET", pfad, null);

    assertThat(antwort.statusCode()).isEqualTo(404);
    nichtZwischenspeicherbar(antwort);
    assertThat(antwort.headers().firstValue("Set-Cookie")).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/bff/login/", "/bff/login/x", "/bff/callback/", "/bff/user/", "/api/bestellungen/",
      "/%61pi/bestellungen", "/API/bestellungen", "/Bff/user", "/bff/LOGIN"})
  @DisplayName("REQ-033: Abgewandelte Pfade führen ohne Session an kein Ziel")
  void abgewandeltePfade(String pfad) throws Exception {
    assertThat(sende("GET", pfad, null).statusCode()).isEqualTo(401);
    assertThat(mitKopf("GET", pfad, null).statusCode()).isEqualTo(401);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: Ein Pfad mit kodiertem Buchstaben verlangt ebenfalls den Header")
  void kodierterBuchstabe() throws Exception {
    istProblem(sende("GET", "/%61pi/bestellungen", anmelden()), 403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/%2e%2e/eigen", "/api/%2E%2E/eigen", "/api;x=1/bestellungen", "/api/bestellungen;x",
      "//api/bestellungen", "/api//bestellungen", "/api/%252e", "/api/./bestellungen", "/api/x/../bestellungen"})
  @DisplayName("REQ-033: Von der Firewall abgelehnte Pfade ergeben 404 und erreichen nichts")
  void firewall(String pfad, CapturedOutput log) throws Exception {
    for (var kennung : new String[] {null, anmelden()}) {
      var antwort = mitKopf("GET", pfad, kennung);

      istProblem(antwort, 404);
      nichtZwischenspeicherbar(antwort);
    }
    assertThat(ziele.angekommen).hasValue(0);
    assertThat(log.getOut()).contains("Anfrage mit unzulässigem Pfad oder Header abgewiesen.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/a%2Fb", "/api/a%5Cb", "/api/%00"})
  @DisplayName("REQ-033: Manche kodierten Pfade weist schon der Server mit 400 ab")
  void vomServerAbgelehnt(String pfad) throws Exception {
    assertThat(mitKopf("GET", pfad, anmelden()).statusCode()).isEqualTo(400);
    assertThat(ziele.angekommen).hasValue(0);
  }

  // --- Außerhalb der geschützten Pfade ------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-034: Ohne eigene Filterkette der Anwendung sind alle übrigen Pfade gesperrt")
  void uebrigeGesperrt() throws Exception {
    var kennung = anmelden();

    istProblem(sende("GET", "/eigen", null), 401);
    istProblem(mitKopf("GET", "/eigen", kennung), 401);
    istProblem(mitKopf("GET", "/konto", kennung), 401);
    // Springs CSRF-Schutz bleibt dort bestehen.
    istProblem(mitKopf("POST", "/eigen", kennung), 403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  // --- Antworten und Protokoll --------------------------------------------------------------------------------------

  @Test
  @DisplayName("NFR-015: Die Library setzt no-store auch dann durch, wenn die Anwendung etwas anderes setzt")
  void anwendungWillZwischenspeichern() throws Exception {
    var antwort = mitKopf("GET", "/api/zwischenspeicherbar", anmelden());

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.headers().allValues("Cache-Control")).containsExactly("no-store");
  }

  @Test
  @DisplayName("NFR-015: Auch eine Antwort auf einen Fehler im Ziel trägt no-store")
  void fehlerImZiel() throws Exception {
    var antwort = mitKopf("GET", "/api/kaputt", anmelden());

    assertThat(antwort.statusCode()).isEqualTo(500);
    nichtZwischenspeicherbar(antwort);
  }

  @Test
  @DisplayName("NFR-016: Ein abgewiesener Header erzeugt genau einen Log-Eintrag ohne Werte")
  void protokoll(CapturedOutput log) throws Exception {
    var kennung = anmelden();
    var falsch = zufall();

    sende("GET", "/api/bestellungen?geheim=" + falsch, kennung, "X-CSRF", falsch);
    mitKopf("GET", "/bff/user", kennung);
    mitKopf("GET", "/api/bestellungen;" + falsch, kennung);

    assertThat(log.getOut().split("Anfrage ohne gültigen Header X-CSRF abgewiesen", -1)).hasSize(2);
    var alles = log.getOut() + log.getErr();
    assertThat(alles.contains(kennung)).isFalse();
    assertThat(alles.contains(falsch)).isFalse();
    assertThat(alles.contains(ACCESS) || alles.contains(REFRESH) || alles.contains(ID_TOKEN)).isFalse();
    // Kein von Spring Boot erzeugtes Passwort.
    assertThat(alles).doesNotContain("generated security password");
  }
}
