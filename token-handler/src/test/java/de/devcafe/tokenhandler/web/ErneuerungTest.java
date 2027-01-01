package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import de.devcafe.tokenhandler.anmeldung.TokenErneuerung;
import de.devcafe.tokenhandler.testserver.Aufruf;
import de.devcafe.tokenhandler.testserver.Endpunkt;
import de.devcafe.tokenhandler.testserver.Stoerung;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Erneuern des Access Token über echtes HTTP, mit dem Test-Identity-Server. */
@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ErneuerungTest.Vertrauenswuerdig.class, ErneuerungTest.Allesfaenger.class})
@ExtendWith(OutputCaptureExtension.class)
class ErneuerungTest extends HttpTest {

  private static final TestIdentityServer IDP = TestIdentityServer.starte();
  private static final Duration GRENZE = Duration.ofSeconds(6);

  @TestConfiguration(proxyBeanMethods = false)
  static class Vertrauenswuerdig {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.vertrauen().sslContext();
    }
  }

  /** Die Fehlerbehandlung der Anwendung: Sie darf die Ausnahmen der Library nicht zu etwas anderem machen. */
  @RestControllerAdvice
  static class Allesfaenger {
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.I_AM_A_TEAPOT)
    void alles() {}
  }

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientGeheimnis);
    registry.add("token-handler.redirect-uri", () -> "https://app.example.com/bff/callback");
  }

  @Autowired
  TokenErneuerung erneuerung;

  /** Die echte Ablage, deren Speichern sich im Einzelfall scheitern lässt. */
  @MockitoSpyBean
  SitzungsAblage gestoerteAblage;

  private ExecutorService parallel;

  @BeforeEach
  void frisch() {
    IDP.zuruecksetzen();
    parallel = Executors.newFixedThreadPool(12);
  }

  @AfterEach
  void ende() {
    IDP.zuruecksetzen();
    parallel.shutdownNow();
  }

  private String einloggen() throws Exception {
    return einloggen(null);
  }

  /** @param bisher Session, die der Browser beim Callback noch mitschickt, oder {@code null} */
  private String einloggen(String bisher) throws Exception {
    var beginn = sende("GET", "/bff/login", null);
    var cookie = beginn.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var ziel = IDP.anmelden(URI.create(beginn.headers().firstValue("Location").orElseThrow()));
    var antwort = sende("GET", ziel.getRawPath() + "?" + ziel.getRawQuery(), null, "Cookie",
        bisher == null ? cookie : cookie + "; __Host-session=" + bisher);
    return antwort.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("__Host-session="))
        .findFirst().orElseThrow().split("[=;]")[1];
  }

  /** Eine Session, deren Access Token gerade abgelaufen ist. */
  private String abgelaufen() throws Exception {
    var kennung = einloggen();
    uhr.vor(Duration.ofSeconds(60));
    return kennung;
  }

  private HttpResponse<String> lade(String kennung) throws IOException, InterruptedException {
    return mitKopf("GET", "/api/token", kennung);
  }

  private List<Future<HttpResponse<String>>> gleichzeitig(int anzahl, String kennung) {
    var antworten = new ArrayList<Future<HttpResponse<String>>>();
    for (var i = 0; i < anzahl; i++) {
      var pfad = i % 2 == 0 ? "/api/token" : "/api/funktion";
      antworten.add(parallel.submit(() -> mitKopf("GET", pfad, kennung)));
    }
    return antworten;
  }

  private void warteAufWartende(int anzahl) {
    var bis = System.nanoTime() + Duration.ofSeconds(4).toNanos();
    while (erneuerung.wartende() < anzahl && System.nanoTime() < bis) {
      Thread.onSpinWait();
    }
    assertThat(erneuerung.wartende()).isEqualTo(anzahl);
  }

  private static HttpResponse<String> von(Future<HttpResponse<String>> antwort) throws Exception {
    return antwort.get(10, TimeUnit.SECONDS);
  }

  private Sitzung gespeichert(String kennung) {
    return ablage.lesen(kennung).orElseThrow();
  }

  private static boolean ausgegeben(String wert) {
    return IDP.geheimeWerte().contains(wert);
  }

  private static void problem(HttpResponse<String> antwort, int status) {
    assertThat(antwort.statusCode()).isEqualTo(status);
    assertThat(antwort.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
    assertThat(antwort.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    assertThat(antwort.headers().firstValue("Cache-Control")).hasValue("no-store");
  }

  private static void cookieGeloescht(HttpResponse<String> antwort) {
    assertThat(antwort.headers().allValues("Set-Cookie")).singleElement().asString()
        .startsWith("__Host-session=;").contains("Max-Age=0", "Secure", "Path=/");
  }

  private static void sessionBleibt(HttpResponse<String> antwort) {
    problem(antwort, 503);
    assertThat(antwort.headers().allValues("Set-Cookie")).isEmpty();
  }

  // --- Erneuern (REQ-038) -------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/token", "/api/funktion"})
  @DisplayName("REQ-038: Ein abgelaufenes Access Token wird ohne den Browser erneuert und gespeichert")
  void erneuert(String pfad) throws Exception {
    var kennung = abgelaufen();
    var alt = gespeichert(kennung);

    var antwort = mitKopf("GET", pfad, kennung);

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.headers().firstValue("Location")).isEmpty();
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
    assertThat(ausgegeben(antwort.body())).isTrue();
    assertThat(antwort.body().equals(alt.client().getAccessToken().getTokenValue())).isFalse();
    var neu = gespeichert(kennung);
    assertThat(neu.client().getAccessToken().getTokenValue().equals(antwort.body())).isTrue();
    assertThat(neu.idToken().equals(alt.idToken())).isTrue();
    // Die Erneuerung verschiebt keine Grenze der Session.
    assertThat(neu.erstellt()).isEqualTo(alt.erstellt());
  }

  @Test
  @DisplayName("REQ-038: Mit mehr als 10 Sekunden Restlaufzeit findet kein Refresh statt, ab 10 Sekunden schon")
  void toleranz() throws Exception {
    var kennung = einloggen();
    uhr.vor(Duration.ofSeconds(49));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isZero();

    uhr.vor(Duration.ofSeconds(1));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({"true,2", "false,1"})
  @DisplayName("REQ-038: Der nächste Refresh nutzt das neue Refresh Token, ohne Rotation weiter das alte")
  void rotation(boolean rotation, int zweites) throws Exception {
    IDP.setzeRotation(rotation);
    var kennung = abgelaufen();
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    uhr.vor(Duration.ofSeconds(60));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);

    assertThat(IDP.protokoll()).filteredOn(a -> "refresh_token".equals(a.grantTyp()))
        .extracting(Aufruf::refreshTokenNummer).containsExactly(1, zweites);
    assertThat(IDP.protokoll()).filteredOn(a -> "refresh_token".equals(a.grantTyp()))
        .extracting(Aufruf::nachweis).containsOnly(Aufruf.ClientNachweis.BASIC);
  }

  // --- Gleichzeitige Anfragen (REQ-039) -----------------------------------------------------------------------------

  @RepeatedTest(10)
  @DisplayName("REQ-039: 10 gleichzeitige Anfragen einer Session ergeben genau einen Refresh und 10 mal 200")
  void zehnGleichzeitig() throws Exception {
    var kennung = abgelaufen();
    var halt = IDP.halteAn(Endpunkt.TOKEN);

    var antworten = gleichzeitig(10, kennung);
    assertThat(halt.warteAufAnfragen(1, Duration.ofSeconds(4))).isTrue();
    warteAufWartende(9);
    halt.gibFrei();

    var tokens = new ArrayList<String>();
    for (var antwort : antworten) {
      assertThat(von(antwort).statusCode()).isEqualTo(200);
      tokens.add(von(antwort).body());
    }
    assertThat(tokens.stream().distinct().count()).isEqualTo(1);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
    assertThat(erneuerung.wartende()).isZero();
  }

  @Test
  @DisplayName("REQ-039: Die Sperre gilt je Session, eine andere wartet nicht")
  void jeSession() throws Exception {
    var eine = einloggen();
    var andere = einloggen();
    uhr.vor(Duration.ofSeconds(60));
    var halt = IDP.halteAn(Endpunkt.TOKEN);

    var erste = gleichzeitig(1, eine);
    var zweite = gleichzeitig(1, andere);

    assertThat(halt.warteAufAnfragen(2, Duration.ofSeconds(4))).isTrue();
    halt.gibFrei();
    assertThat(von(erste.get(0)).statusCode()).isEqualTo(200);
    assertThat(von(zweite.get(0)).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-039: Wird die Session während des Refresh beendet, entsteht sie nicht neu und es folgt 401")
  void waehrendDessenBeendet() throws Exception {
    var kennung = abgelaufen();
    var halt = IDP.halteAn(Endpunkt.TOKEN);
    var antwort = gleichzeitig(1, kennung).get(0);
    assertThat(halt.warteAufAnfragen(1, Duration.ofSeconds(4))).isTrue();

    sitzungen.loeschen(kennung);
    halt.gibFrei();

    problem(von(antwort), 401);
    // Kein Löschen des Cookies: Inzwischen kann es zu einem neuen Login gehören.
    assertThat(von(antwort).headers().allValues("Set-Cookie")).isEmpty();
    assertThat(ablage.lesen(kennung).isEmpty()).isTrue();
  }

  // --- Abgelehnt (REQ-040) ------------------------------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/token", "/api/funktion"})
  @DisplayName("REQ-040: Ein widerrufenes Refresh Token beendet die Session: 401 und das Cookie wird gelöscht")
  void widerrufen(String pfad) throws Exception {
    var kennung = abgelaufen();
    IDP.verwerfeRefreshTokens();

    var antwort = mitKopf("GET", pfad, kennung);

    problem(antwort, 401);
    cookieGeloescht(antwort);
    assertThat(ablage.lesen(kennung).isEmpty()).isTrue();
    assertThat(ziele.angekommen).hasValue(0);
    assertThat(mitKopf("GET", "/bff/user", kennung).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-040: Gleichzeitige Anfragen teilen die Ablehnung: ein Refresh, alle 401 mit gelöschtem Cookie")
  void gemeinsamAbgelehnt() throws Exception {
    var kennung = abgelaufen();
    IDP.verwerfeRefreshTokens();
    var halt = IDP.halteAn(Endpunkt.TOKEN);

    var antworten = gleichzeitig(10, kennung);
    assertThat(halt.warteAufAnfragen(1, Duration.ofSeconds(4))).isTrue();
    warteAufWartende(9);
    halt.gibFrei();

    for (var antwort : antworten) {
      problem(von(antwort), 401);
      cookieGeloescht(von(antwort));
    }
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-040: Ohne Refresh Token endet die Session mit dem Ablauf des Access Token")
  void ohneRefreshToken() throws Exception {
    var vorlage = gespeichert(einloggen()).client();
    var jetzt = uhr.instant();
    var client = new OAuth2AuthorizedClient(vorlage.getClientRegistration(), vorlage.getPrincipalName(),
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, zufall(), jetzt.minusSeconds(60), jetzt));
    var kennung = sitzungen.anlegen(client, ID_TOKEN, NAME);

    var antwort = lade(kennung);

    problem(antwort, 401);
    cookieGeloescht(antwort);
    assertThat(IDP.refreshAufrufe()).isZero();
    assertThat(ablage.lesen(kennung).isEmpty()).isTrue();
  }

  // --- Störungen (REQ-041) ------------------------------------------------------------------------------------------

  private static Stoerung stoerung(String art) {
    return switch (art) {
      case "500" -> Stoerung.serverfehler(500);
      case "503" -> Stoerung.serverfehler(503);
      case "500 mit invalid_grant" -> Stoerung.antwort(500, "{\"error\":\"invalid_grant\"}");
      case "invalid_client" -> Stoerung.ablehnung("invalid_client");
      case "invalid_request" -> Stoerung.ablehnung("invalid_request");
      case "leere Antwort" -> Stoerung.antwort(200, "{}");
      case "kein JSON" -> Stoerung.antwort(200, "kaputt");
      case "Weiterleitung" -> Stoerung.weiterleitung(IDP.abmeldeAdresse());
      case "Abbruch" -> Stoerung.verbindungsabbruch();
      case "Abbruch im Inhalt" -> Stoerung.abbruchNachKopf();
      default -> Stoerung.troepfeln();
    };
  }

  @ParameterizedTest
  @ValueSource(strings = {"500", "503", "500 mit invalid_grant", "invalid_client", "invalid_request", "leere Antwort",
      "kein JSON", "Weiterleitung", "Abbruch", "Abbruch im Inhalt", "Tröpfeln"})
  @DisplayName("REQ-041: Jede Störung außer invalid_grant ergibt höchstens nach 6 Sekunden 503, die Session bleibt")
  void stoerungen(String art, CapturedOutput log) throws Exception {
    var kennung = abgelaufen();
    IDP.stoere(Endpunkt.TOKEN, stoerung(art));
    var vorher = log.getAll().length();
    var start = System.nanoTime();

    var antwort = lade(kennung);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(GRENZE);
    sessionBleibt(antwort);
    assertThat(ablage.lesen(kennung).isPresent()).isTrue();
    assertThat(IDP.aufrufe(Endpunkt.ABMELDUNG)).isZero();
    var neu = log.getAll().substring(vorher);
    assertThat(neu.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "Erneuerung des Access Token fehlgeschlagen");
    assertThat(neu.contains(kennung) || IDP.geheimeWerte().stream().anyMatch(neu::contains)).isFalse();
  }

  @Test
  @DisplayName("REQ-041: Ein gestoppter Identity Server ergibt 503; läuft er wieder, gelingt der Refresh")
  void gestoppt() throws Exception {
    var kennung = abgelaufen();
    IDP.stoppe();
    var start = System.nanoTime();

    sessionBleibt(lade(kennung));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(GRENZE);

    IDP.starteWieder();
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: Hängt der Identity Server, bekommen alle Anfragen der Session binnen 6 Sekunden 503")
  void haengt() throws Exception {
    var kennung = abgelaufen();
    IDP.halteAn(Endpunkt.TOKEN);
    var start = System.nanoTime();

    for (var antwort : gleichzeitig(10, kennung)) {
      sessionBleibt(von(antwort));
    }

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(GRENZE);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
    assertThat(ablage.lesen(kennung).isPresent()).isTrue();
  }

  @Test
  @DisplayName("REQ-041: Ein gestoppter Identity Server ergibt beim Callback 503 ohne Session")
  void callbackGestoppt() throws Exception {
    var beginn = sende("GET", "/bff/login", null);
    var cookie = beginn.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var ziel = IDP.anmelden(URI.create(beginn.headers().firstValue("Location").orElseThrow()));
    IDP.stoppe();

    var antwort = sende("GET", ziel.getRawPath() + "?" + ziel.getRawQuery(), null, "Cookie", cookie);

    problem(antwort, 503);
    assertThat(antwort.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
  }

  // --- Neuer Login während eines Refresh (REQ-040) ------------------------------------------------------------------

  @Test
  @DisplayName("REQ-040: Eine späte Ablehnung löscht das Cookie eines inzwischen erfolgten neuen Logins nicht")
  void spaeteAblehnung(CapturedOutput log) throws Exception {
    var alt = abgelaufen();
    var halt = IDP.halteRefreshAn();
    var antworten = gleichzeitig(5, alt);
    assertThat(halt.warteAufAnfragen(1, Duration.ofSeconds(4))).isTrue();
    warteAufWartende(4);
    var vorher = log.getAll().length();

    var neu = einloggen(alt);
    IDP.stoere(Endpunkt.TOKEN, Stoerung.ablehnung("invalid_grant"));
    halt.gibFrei();

    for (var antwort : antworten) {
      problem(von(antwort), 401);
      assertThat(von(antwort).headers().allValues("Set-Cookie")).isEmpty();
    }
    assertThat(lade(neu).statusCode()).isEqualTo(200);
    var eintraege = log.getAll().substring(vorher);
    assertThat(eintraege.lines().filter(z -> z.contains(" WARN "))).singleElement().asString()
        .contains("Session bestand nicht mehr").doesNotContain("Session beendet");
  }

  // --- Gestörtes Speichern (REQ-041, REQ-053) -----------------------------------------------------------------------

  /** Lässt nur das Speichern erneuerter Tokens scheitern, so oft wie verlangt. */
  private AtomicInteger speichernScheitert(int mal) {
    var versuche = new AtomicInteger();
    doAnswer(aufruf -> {
      String kennung = aufruf.getArgument(0);
      UnaryOperator<Sitzung> aenderung = aufruf.getArgument(1);
      var stand = gestoerteAblage.lesen(kennung).orElseThrow();
      var neueTokens = aenderung.apply(stand).client() != stand.client();
      if (neueTokens && versuche.incrementAndGet() <= mal) {
        throw new IllegalStateException("Fehler bei " + kennung);
      }
      return aufruf.callRealMethod();
    }).when(gestoerteAblage).aendern(anyString(), any());
    return versuche;
  }

  @Test
  @DisplayName("REQ-053: Gelingt das Speichern erst beim zweiten Versuch, folgt 200 und genau ein INFO")
  void speichernEinmalGestoert(CapturedOutput log) throws Exception {
    var kennung = abgelaufen();
    var versuche = speichernScheitert(1);
    var vorher = log.getAll().length();

    assertThat(lade(kennung).statusCode()).isEqualTo(200);

    assertThat(versuche).hasValue(2);
    var eintraege = log.getAll().substring(vorher);
    assertThat(eintraege.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" INFO ", "Access Token erneuert");
    assertThat(eintraege.contains(kennung)).isFalse();
    // Gespeichert ist das neue Refresh Token: Der nächste Refresh gelingt.
    uhr.vor(Duration.ofSeconds(60));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-041: Scheitert auch der zweite Versuch zu speichern, folgt 503 und genau ein WARN")
  void speichernDauerndGestoert(CapturedOutput log) throws Exception {
    var kennung = abgelaufen();
    var versuche = speichernScheitert(Integer.MAX_VALUE);
    var vorher = log.getAll().length();

    sessionBleibt(lade(kennung));

    assertThat(versuche).hasValue(2);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
    var eintraege = log.getAll().substring(vorher);
    assertThat(eintraege.lines().filter(z -> z.contains(" INFO ") || z.contains(" WARN ") || z.contains(" ERROR ")))
        .singleElement().asString().contains(" WARN ", "Erneuerung des Access Token fehlgeschlagen");
    assertThat(eintraege.contains(kennung) || IDP.geheimeWerte().stream().anyMatch(eintraege::contains)).isFalse();
  }

  // --- Laufzeit des Tokens (REQ-038) --------------------------------------------------------------------------------

  private Duration laufzeit(String kennung) {
    var token = gespeichert(kennung).client().getAccessToken();
    return Duration.between(token.getIssuedAt(), token.getExpiresAt());
  }

  private void erstNach50SekundenErneuert(String kennung) throws Exception {
    assertThat(laufzeit(kennung)).isEqualTo(Duration.ofSeconds(60));
    uhr.vor(Duration.ofSeconds(49));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isZero();
    uhr.vor(Duration.ofSeconds(1));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
    assertThat(laufzeit(kennung)).isEqualTo(Duration.ofSeconds(60));
  }

  @Test
  @DisplayName("REQ-038: Ohne expires_in gelten 60 Sekunden, beim Login wie beim Refresh")
  void ohneExpiresIn() throws Exception {
    IDP.setzeExpiresIn(null);

    erstNach50SekundenErneuert(einloggen());
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-5", "bald"})
  @DisplayName("REQ-038: Ein unbrauchbares expires_in zählt wie ein fehlendes")
  void unbrauchbaresExpiresIn(String angabe) throws Exception {
    IDP.setzeExpiresIn(angabe);

    erstNach50SekundenErneuert(einloggen());
  }

  @Test
  @DisplayName("REQ-038: Bei kurzer Laufzeit beginnt der Refresh erst ab der Hälfte, nicht bei jeder Anfrage")
  void kurzeLaufzeit() throws Exception {
    IDP.setzeAccessTokenLaufzeit(Duration.ofSeconds(8));
    var kennung = einloggen();
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    uhr.vor(Duration.ofSeconds(3));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isZero();

    uhr.vor(Duration.ofSeconds(1));
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshAufrufe()).isEqualTo(1);
  }

  // --- Antwort eines Controllers, der schon schreibt (REQ-040, REQ-041) ---------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"/api/strom", "/api/schreiber"})
  @DisplayName("REQ-040: Auch mit geöffnetem Strom oder Writer kommt 401 an und das Cookie wird gelöscht")
  void abgelehntBeimSchreiben(String pfad) throws Exception {
    var kennung = abgelaufen();
    IDP.verwerfeRefreshTokens();

    var antwort = mitKopf("GET", pfad, kennung);

    problem(antwort, 401);
    cookieGeloescht(antwort);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/strom", "/api/schreiber"})
  @DisplayName("REQ-041: Auch mit geöffnetem Strom oder Writer kommt 503 an")
  void gestoertBeimSchreiben(String pfad) throws Exception {
    var kennung = abgelaufen();
    IDP.stoere(Endpunkt.TOKEN, Stoerung.serverfehler(503));
    var ueblich = lade(kennung).headers().firstValue("Content-Type").orElseThrow();

    var antwort = mitKopf("GET", pfad, kennung);

    sessionBleibt(antwort);
    // Hat die Anwendung den Writer schon geholt, ergänzt der Server den Zeichensatz nicht mehr im Header.
    var erwartet = pfad.equals("/api/strom") ? ueblich : "application/problem+json";
    assertThat(antwort.headers().firstValue("Content-Type")).hasValue(erwartet);
  }

  @Test
  @DisplayName("REQ-040: Ist die Antwort schon abgeschickt, wird nichts mehr geschrieben und kein Cookie gesetzt")
  void schonAbgeschickt() throws Exception {
    var kennung = abgelaufen();
    IDP.verwerfeRefreshTokens();

    var antwort = mitKopf("GET", "/api/abgeschickt", kennung);

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.body()).isEqualTo("vorab");
    assertThat(antwort.headers().allValues("Set-Cookie")).isEmpty();
    assertThat(ablage.lesen(kennung).isEmpty()).isTrue();
  }

  // --- Protokoll (REQ-053) ------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-053: Ein Refresh erzeugt genau einen Log-Eintrag mit Zeitpunkt, ohne Token und Session-ID")
  void protokoll(CapturedOutput log) throws Exception {
    var kennung = abgelaufen();
    var vorher = log.getAll().length();

    assertThat(lade(kennung).statusCode()).isEqualTo(200);
    assertThat(lade(kennung).statusCode()).isEqualTo(200);

    var neu = log.getAll().substring(vorher);
    assertThat(neu.lines().filter(z -> z.contains("Access Token"))).singleElement().asString()
        .contains(" INFO ", "Access Token erneuert")
        .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*");
    var alles = log.getAll();
    assertThat(alles.contains(kennung) || IDP.geheimeWerte().stream().anyMatch(alles::contains)).isFalse();
  }
}
