package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.testserver.Endpunkt;
import de.devcafe.tokenhandler.testserver.Stoerung;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Login und Callback über echtes HTTP, mit dem Test-Identity-Server per HTTPS. */
@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LoginTest.Vertrauenswuerdig.class)
@ExtendWith(OutputCaptureExtension.class)
class LoginTest extends HttpTest {

  private static final String RUECKADRESSE = "https://app.example.com/bff/callback";
  // Lebt bis zum Ende der JVM: Der zwischengespeicherte Kontext braucht ihn so lange.
  private static final TestIdentityServer IDP = TestIdentityServer.starte();

  @TestConfiguration(proxyBeanMethods = false)
  static class Vertrauenswuerdig {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.vertrauen().sslContext();
    }
  }

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientGeheimnis);
    registry.add("token-handler.redirect-uri", () -> RUECKADRESSE);
  }

  @Autowired
  ApplicationContext kontext;

  /** Alles, was die Anwendung an den Browser gesendet hat. */
  private final List<String> gesendet = new ArrayList<>();

  /** Ein begonnener Login: Cookie und Ziel beim Identity Server. */
  private record Beginn(String cookie, URI ziel) {
    Map<String, String> parameter() {
      return LoginTest.parameter(ziel);
    }
  }

  @BeforeEach
  void frisch() {
    IDP.zuruecksetzen();
  }

  private static Map<String, String> parameter(URI adresse) {
    var werte = new LinkedHashMap<String, String>();
    for (var paar : adresse.getRawQuery().split("&")) {
      var teile = paar.split("=", 2);
      werte.put(teile[0], URLDecoder.decode(teile[1], StandardCharsets.UTF_8));
    }
    return werte;
  }

  private static URI mitParameter(URI adresse, String name, String wert) {
    var text = adresse.toString().replaceFirst("([?&]" + name + "=)[^&]*", "$1" + wert);
    assertThat(text.equals(adresse.toString())).isFalse();
    return URI.create(text);
  }

  private HttpResponse<String> merke(HttpResponse<String> antwort) {
    gesendet.add(antwort.headers().map() + antwort.body());
    return antwort;
  }

  private static String cookie(HttpResponse<?> antwort, String name) {
    return antwort.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "="))
        .findFirst().orElseThrow();
  }

  private static String wert(String cookie) {
    return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
  }

  private Beginn beginne() throws Exception {
    var antwort = merke(sende("GET", "/bff/login", null));
    assertThat(antwort.statusCode()).isEqualTo(302);
    return new Beginn(wert(cookie(antwort, "__Host-login")),
        URI.create(antwort.headers().firstValue("Location").orElseThrow()));
  }

  /** Der Browser folgt der Rückleitung des Identity Servers. */
  private HttpResponse<String> rueckkehr(URI ziel, String loginCookie, String sitzung)
      throws IOException, InterruptedException {
    var cookies = new ArrayList<String>();
    if (loginCookie != null) {
      cookies.add("__Host-login=" + loginCookie);
    }
    if (sitzung != null) {
      cookies.add("__Host-session=" + sitzung);
    }
    var pfad = ziel.getRawPath() + (ziel.getRawQuery() == null ? "" : "?" + ziel.getRawQuery());
    return merke(cookies.isEmpty() ? sende("GET", pfad, null)
        : sende("GET", pfad, null, "Cookie", String.join("; ", cookies)));
  }

  private void abgebrochen(HttpResponse<String> antwort, int status) {
    assertThat(antwort.statusCode()).isEqualTo(status);
    assertThat(antwort.body()).matches("\\{\"title\":\"[A-Za-z ]+\",\"status\":" + status + "}");
    assertThat(antwort.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
    assertThat(antwort.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(antwort.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
  }

  // --- Login starten (REQ-025) --------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-025: /bff/login leitet mit Authorization Code, PKCE S256, state und Nonce zum Identity Server")
  void weiterleitung() throws Exception {
    var antwort = sende("GET", "/bff/login", null, "X-Forwarded-Host", "boese.example.org");

    assertThat(antwort.statusCode()).isEqualTo(302);
    var ziel = URI.create(antwort.headers().firstValue("Location").orElseThrow());
    assertThat(ziel.toString()).startsWith(IDP.autorisierungsAdresse() + "?");
    var p = parameter(ziel);
    assertThat(p).containsEntry("response_type", "code").containsEntry("code_challenge_method", "S256")
        .containsEntry("client_id", IDP.clientId()).containsEntry("redirect_uri", RUECKADRESSE)
        .containsKeys("state", "nonce", "code_challenge").doesNotContainKey("code_verifier");
    assertThat(p.get("scope").split(" ")).contains("openid", "profile");
    assertThat(antwort.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(antwort.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
  }

  @Test
  @DisplayName("REQ-025: Die Antwort setzt __Host-login und enthält keinen PKCE-Verifier")
  void loginCookie() throws Exception {
    var antwort = sende("GET", "/bff/login", null);

    var cookie = cookie(antwort, "__Host-login");
    assertThat(cookie).contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/", "Max-Age=600")
        .doesNotContain("Domain");
    assertThat(antwort.headers().allValues("Set-Cookie")).hasSize(1);
    assertThat(antwort.body()).isEmpty();
    assertThat(antwort.headers().map().toString()).doesNotContain("code_verifier");
  }

  // --- Login abschließen (REQ-026, REQ-029) -------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-026: Ein gültiger Callback ergibt 303 zur Startseite, setzt die Session und löscht __Host-login")
  void erfolg() throws Exception {
    var beginn = beginne();

    var antwort = rueckkehr(IDP.anmelden(beginn.ziel()), beginn.cookie(), null);

    assertThat(antwort.statusCode()).isEqualTo(303);
    assertThat(antwort.headers().firstValue("Location")).hasValue("/");
    assertThat(antwort.headers().firstValue("Cache-Control")).hasValue("no-store");
    assertThat(antwort.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
    assertThat(cookie(antwort, "__Host-login")).contains("Max-Age=0");
    var sitzung = cookie(antwort, "__Host-session");
    assertThat(sitzung).contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/").doesNotContain("Domain", "Max-Age");

    var inhalt = ablage.lesen(wert(sitzung)).orElseThrow();
    assertThat(inhalt.client().getRefreshToken() != null).isTrue();
    assertThat(IDP.geheimeWerte().contains(inhalt.idToken())).isTrue();
    var benutzer = mitKopf("GET", "/bff/user", wert(sitzung));
    assertThat(benutzer.body()).isEqualTo("{\"anzeigename\":\"Anna Beispiel\"}");
    assertThat(IDP.codeEinloesungen()).isEqualTo(1);
    // Keine zweite Ablage für Tokens neben der Session.
    assertThat(kontext.getBeanNamesForType(OAuth2AuthorizedClientService.class)).isEmpty();
  }

  @Test
  @DisplayName("REQ-026: Die vor dem Login gesetzte Session ist danach ungültig")
  void alteSession() throws Exception {
    var alt = anmelden();
    var beginn = beginne();

    var antwort = rueckkehr(IDP.anmelden(beginn.ziel()), beginn.cookie(), alt);

    var neu = wert(cookie(antwort, "__Host-session"));
    assertThat(neu.equals(alt)).isFalse();
    assertThat(mitKopf("GET", "/bff/user", alt).statusCode()).isEqualTo(401);
    assertThat(mitKopf("GET", "/bff/user", neu).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-029: Keine Antwort von Login, Callback und Benutzer enthält ein Token")
  void keineTokens() throws Exception {
    var beginn = beginne();
    var antwort = rueckkehr(IDP.anmelden(beginn.ziel()), beginn.cookie(), null);
    merke(mitKopf("GET", "/bff/user", wert(cookie(antwort, "__Host-session"))));

    var alles = String.join("\n", gesendet);
    assertThat(IDP.geheimeWerte()).hasSizeGreaterThan(3);
    assertThat(IDP.geheimeWerte().stream().noneMatch(alles::contains)).isTrue();
  }

  // --- Ungültiger Callback (REQ-027) --------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-027: Fehlender oder falscher state und fremdes Cookie ergeben 400 und verbrauchen den Login nicht")
  void falscherState() throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    var alt = anmelden();

    var code = parameter(ziel).get("code");
    abgebrochen(rueckkehr(URI.create(RUECKADRESSE + "?code=" + code), beginn.cookie(), alt), 400);
    abgebrochen(rueckkehr(mitParameter(ziel, "state", "falsch"), beginn.cookie(), alt), 400);
    abgebrochen(rueckkehr(ziel, null, alt), 400);
    abgebrochen(rueckkehr(ziel, zufall(), alt), 400);
    abgebrochen(rueckkehr(URI.create(RUECKADRESSE), beginn.cookie(), alt), 400);
    assertThat(IDP.codeEinloesungen()).isZero();
    // Ein fremder Callback meldet niemanden ab.
    assertThat(mitKopf("GET", "/bff/user", alt).statusCode()).isEqualTo(200);

    assertThat(rueckkehr(ziel, beginn.cookie(), null).statusCode()).isEqualTo(303);
  }

  @Test
  @DisplayName("REQ-027: Ein bereits benutzter state ergibt 400 ohne Session")
  void benutzterState() throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    assertThat(rueckkehr(ziel, beginn.cookie(), null).statusCode()).isEqualTo(303);

    abgebrochen(rueckkehr(ziel, beginn.cookie(), null), 400);
    assertThat(IDP.codeEinloesungen()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: Ein abgelaufener Login ergibt 400")
  void abgelaufen() throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    uhr.vor(Duration.ofMinutes(10));

    abgebrochen(rueckkehr(ziel, beginn.cookie(), null), 400);
    assertThat(IDP.codeEinloesungen()).isZero();
  }

  @Test
  @DisplayName("REQ-027: Ein zweiter Login im selben Browser ersetzt das Cookie, der erste Callback ergibt 400")
  void zweiterTab() throws Exception {
    var erster = beginne();
    var zweiter = beginne();

    abgebrochen(rueckkehr(IDP.anmelden(erster.ziel()), zweiter.cookie(), null), 400);
    assertThat(rueckkehr(IDP.anmelden(zweiter.ziel()), zweiter.cookie(), null).statusCode()).isEqualTo(303);
  }

  @Test
  @DisplayName("REQ-027: Eine Fehlerantwort des Identity Servers ergibt 400, auch mit fremdem state")
  void fehlerantwort() throws Exception {
    IDP.stoere(Endpunkt.AUTORISIERUNG, Stoerung.ablehnung("access_denied"));
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    assertThat(parameter(ziel)).containsEntry("error", "access_denied");

    abgebrochen(rueckkehr(mitParameter(ziel, "state", "fremd"), beginn.cookie(), null), 400);
    abgebrochen(rueckkehr(ziel, beginn.cookie(), null), 400);
    assertThat(IDP.aufrufe(Endpunkt.TOKEN)).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"nonce", "code_challenge"})
  @DisplayName("REQ-027: Passt die Nonce oder der PKCE-Verifier nicht zum Login, entsteht keine Session")
  void gebunden(String name) throws Exception {
    var beginn = beginne();
    var verfaelscht = mitParameter(beginn.ziel(), name, zufall());

    abgebrochen(rueckkehr(IDP.anmelden(verfaelscht), beginn.cookie(), null), 400);
    assertThat(IDP.codeEinloesungen()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: Ein abgelehnter code ergibt 400 und die Antwort nennt ihn nicht")
  void abgelehnterCode() throws Exception {
    var beginn = beginne();
    var falsch = zufall();

    var antwort = rueckkehr(mitParameter(IDP.anmelden(beginn.ziel()), "code", falsch), beginn.cookie(), null);

    abgebrochen(antwort, 400);
    assertThat(antwort.body().contains(falsch)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"code", "state", "error"})
  @DisplayName("REQ-027: Mehrfache Parameter am Callback ergeben 400, ohne den Code einzulösen")
  void mehrfach(String name) throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    var wert = name.equals("error") ? "a&error=b" : parameter(ziel).get(name);

    abgebrochen(rueckkehr(URI.create(ziel + "&" + name + "=" + wert), beginn.cookie(), null), 400);
    assertThat(IDP.codeEinloesungen()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT", "DELETE"})
  @DisplayName("REQ-027: Am Callback zählt nur GET, alles andere ergibt 400")
  void andereMethode(String methode) throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());

    var antwort = sende(methode, ziel.getRawPath() + "?" + ziel.getRawQuery(), null, "Cookie",
        "__Host-login=" + beginn.cookie());

    abgebrochen(antwort, 400);
    assertThat(IDP.codeEinloesungen()).isZero();
  }

  // --- Identity Server nicht erreichbar (Naht für T-031) ------------------------------------------------------------

  @Test
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-025: Das Laden der Angaben geschieht erst beim Login, ein Fehlschlag wird nicht zwischengespeichert")
  void angabenErstBeimLogin() throws Exception {
    assertThat(IDP.aufrufe(Endpunkt.DISCOVERY)).isZero();
    IDP.stoere(Endpunkt.DISCOVERY, Stoerung.serverfehler(500));
    var antwort = sende("GET", "/bff/login", null);
    abgebrochen(antwort, 503);
    assertThat(antwort.headers().allValues("Set-Cookie")).isEmpty();
    IDP.entstoere(Endpunkt.DISCOVERY);
    IDP.stoppe();
    abgebrochen(sende("GET", "/bff/login", null), 503);
    IDP.starteWieder();

    beginne();
    beginne();
    assertThat(IDP.aufrufe(Endpunkt.DISCOVERY)).isEqualTo(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"TOKEN", "SCHLUESSEL"})
  @DirtiesContext(methodMode = DirtiesContext.MethodMode.BEFORE_METHOD)
  @DisplayName("REQ-027: Bricht die Verbindung beim Callback ab, folgt 503 ohne Session")
  void abbruch(String endpunkt) throws Exception {
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    IDP.stoere(Endpunkt.valueOf(endpunkt), Stoerung.verbindungsabbruch());

    abgebrochen(rueckkehr(ziel, beginn.cookie(), null), 503);
  }

  // --- Protokoll (NFR-016) ------------------------------------------------------------------------------------------

  @Test
  @DisplayName("NFR-016: Jeder fehlgeschlagene Login erzeugt genau einen Log-Eintrag, kein Log enthält geheime Werte")
  void protokoll(CapturedOutput log) throws Exception {
    var geheim = new ArrayList<String>();
    var beginn = beginne();
    var ziel = IDP.anmelden(beginn.ziel());
    var antwort = rueckkehr(ziel, beginn.cookie(), null);
    var sitzung = wert(cookie(antwort, "__Host-session"));
    geheim.addAll(List.of(beginn.cookie(), beginn.parameter().get("state"), beginn.parameter().get("nonce"), sitzung));
    var vorher = log.getAll().length();

    var zweiter = beginne();
    var abgelehnt = zufall();
    geheim.addAll(List.of(zweiter.cookie(), abgelehnt, zweiter.parameter().get("state")));
    var zweitesZiel = IDP.anmelden(zweiter.ziel());
    rueckkehr(mitParameter(zweitesZiel, "state", abgelehnt), zweiter.cookie(), sitzung);
    rueckkehr(mitParameter(zweitesZiel, "code", abgelehnt), zweiter.cookie(), sitzung);
    rueckkehr(URI.create(RUECKADRESSE + "?error=" + abgelehnt + "&state=" + abgelehnt), zweiter.cookie(), sitzung);
    rueckkehr(URI.create(RUECKADRESSE + "?code=a&code=" + abgelehnt), zweiter.cookie(), sitzung);

    var neu = log.getAll().substring(vorher);
    assertThat(neu.lines().filter(z -> z.contains("Login fehlgeschlagen")).count()).isEqualTo(4);
    assertThat(neu.lines().filter(z -> z.contains(" WARN ") || z.contains(" ERROR ")).count()).isEqualTo(4);
    geheim.addAll(IDP.geheimeWerte());
    var alles = log.getAll();
    assertThat(geheim.stream().noneMatch(alles::contains)).isTrue();
    assertThat(alles.lines().filter(z -> z.contains("code_verifier")).collect(Collectors.toList()).isEmpty()).isTrue();
  }
}
