package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Login und API-Aufruf über echtes HTTP gegen einen Test-Identity-Server und eine Test-API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class DurchstichTest {

  static final TestIdentityServer IDP = new TestIdentityServer();
  static final List<Headers> BEI_DER_API = new CopyOnWriteArrayList<>();
  static volatile int apiStatus = 200;
  static final HttpServer API = api();

  @LocalServerPort int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) throws IOException {
    var geheimnis = Files.createTempFile("client-secret", "");
    geheimnis.toFile().deleteOnExit();
    Files.writeString(geheimnis, TestIdentityServer.CLIENT_SECRET);
    registry.add("bff.issuer", IDP::issuer);
    registry.add("bff.client-secret-datei", geheimnis::toString);
    registry.add("bff.bestell-api", () -> "http://127.0.0.1:" + API.getAddress().getPort());
  }

  @AfterAll
  static void stoppe() {
    IDP.stoppe();
    API.stop(0);
  }

  @BeforeEach
  void leere() {
    BEI_DER_API.clear();
    apiStatus = 200;
  }

  @Test
  @DisplayName("REQ-025: /bff/login leitet mit Code, state, nonce und PKCE S256 zum Identity Server weiter")
  void loginStart() throws Exception {
    var antwort = hole("/bff/login");

    assertThat(antwort.statusCode()).isEqualTo(302);
    var ziel = antwort.headers().firstValue("Location").orElseThrow();
    assertThat(ziel).startsWith(IDP.issuer() + "/protocol/openid-connect/auth?");
    var p = TestIdentityServer.parameter(URI.create(ziel).getRawQuery());
    assertThat(p).containsEntry("response_type", "code").containsEntry("client_id", "bestell-bff")
        .containsEntry("redirect_uri", "https://app.example.com/bff/callback").containsEntry("code_challenge_method", "S256");
    assertThat(p.get("state")).isNotBlank();
    assertThat(p.get("nonce")).isNotBlank();
    assertThat(p.get("code_challenge")).hasSize(43);
    assertThat(p.get("scope").split(" ")).containsExactlyInAnyOrder("openid", "profile", "basic");
    assertThat(p).doesNotContainKey("code_verifier");
  }

  @Test
  @DisplayName("REQ-025: Die Antwort setzt nur __Host-login mit geschützten Attributen und ohne Inhalt aus dem Login")
  void loginCookie() throws Exception {
    var antwort = hole("/bff/login");

    var cookies = antwort.headers().allValues("Set-Cookie");
    assertThat(cookies).hasSize(1);
    assertThat(cookies.getFirst()).startsWith("__Host-login=")
        .contains("; Path=/", "; Secure", "; HttpOnly", "; SameSite=Strict", "; Max-Age=600")
        .doesNotContain("Domain");
    // 256 Bit Zufall, sonst nichts: weder Verifier noch state.
    assertThat(wert(cookies.getFirst())).matches("[A-Za-z0-9_-]{43}");
    var p = TestIdentityServer.parameter(URI.create(antwort.headers().firstValue("Location").orElseThrow()).getRawQuery());
    assertThat(cookies.getFirst()).doesNotContain(p.get("state"));
  }

  @Test
  @DisplayName("REQ-026: Der Callback legt eine Session an, leitet mit 303 weiter und löscht __Host-login")
  void callback() throws Exception {
    var login = beginne();

    var antwort = hole(login.callback(), "Cookie", login.cookie());

    assertThat(antwort.statusCode()).isEqualTo(303);
    assertThat(antwort.headers().firstValue("Location")).hasValue("/");
    var session = setzt(antwort, "__Host-session");
    assertThat(session).contains("; Path=/", "; Secure", "; HttpOnly", "; SameSite=Strict").doesNotContain("Domain");
    assertThat(setzt(antwort, "__Host-login")).startsWith("__Host-login=;").contains("Max-Age=0");
    assertThat(antwort.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("JSESSIONID"));
    // Der Verifier ging nur an den Identity Server, nie an den Browser.
    assertThat(IDP.verifier).isNotEmpty();
    assertThat(antwort.headers().map().toString()).doesNotContain(IDP.verifier.getLast());
  }

  @Test
  @DisplayName("REQ-026: Ein vor dem Login gesetzter Wert von __Host-session gilt danach nicht")
  void alteSession() throws Exception {
    var alt = meldeAn();
    var login = beginne();

    var antwort = hole(login.callback(), "Cookie", login.cookie() + "; " + alt);

    assertThat(antwort.statusCode()).isEqualTo(303);
    assertThat(paar(setzt(antwort, "__Host-session"))).isNotEqualTo(alt);
    assertThat(api(alt).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-027: Falscher, fehlender oder benutzter state ergibt 400 ohne Session")
  void falscherState() throws Exception {
    var login = beginne();
    var falsch = "/bff/callback?code=x&state=falsch";

    ohneSession(hole(falsch, "Cookie", login.cookie()));
    ohneSession(hole("/bff/callback?code=x", "Cookie", login.cookie()));
    ohneSession(hole(login.callback()));
    assertThat(hole(login.callback(), "Cookie", login.cookie()).statusCode()).isEqualTo(303);
    ohneSession(hole(login.callback(), "Cookie", login.cookie()));
  }

  @Test
  @DisplayName("REQ-027: Fehlerantwort oder abgelehnter Code ergibt 400 ohne code und Tokens in der Antwort")
  void abgelehnt() throws Exception {
    var login = beginne();
    var fehler = hole("/bff/callback?error=access_denied&state=" + login.state(), "Cookie", login.cookie());
    ohneSession(fehler);

    var zweiter = beginne();
    var antwort = hole("/bff/callback?code=unbekannter-code&state=" + zweiter.state(), "Cookie", zweiter.cookie());
    ohneSession(antwort);
    assertThat(antwort.body()).doesNotContain("unbekannter-code", "invalid_grant");
  }

  @Test
  @DisplayName("REQ-032: GET /api/bestellungen kommt mit dem Access Token der Session bei der API an")
  void weiterleitung() throws Exception {
    var session = meldeAn();

    var antwort = api(session);

    assertThat(antwort.statusCode()).isEqualTo(200);
    assertThat(antwort.body()).isEqualTo("[{\"nummer\":\"T-1\"}]");
    assertThat(BEI_DER_API).hasSize(1);
    assertThat(BEI_DER_API.getFirst().get("Authorization"))
        .containsExactly("Bearer " + IDP.ausgegebeneTokens.get(IDP.ausgegebeneTokens.size() - 3));
  }

  @Test
  @DisplayName("REQ-032: Cookies und ein eigener Authorization-Header erreichen die API nicht")
  void ohneFremdes() throws Exception {
    var session = meldeAn();

    var antwort = hole("/api/bestellungen", "X-CSRF", "1", "Cookie", session + "; anderes=wert",
        "Authorization", "Bearer eingeschleust", "authorization", "Basic ZWluZ2VzY2hsZXVzdA==");

    assertThat(antwort.statusCode()).isEqualTo(200);
    var beiDerApi = BEI_DER_API.getFirst();
    assertThat(beiDerApi.containsKey("Cookie")).isFalse();
    assertThat(beiDerApi.get("Authorization")).hasSize(1);
    assertThat(beiDerApi.getFirst("Authorization")).startsWith("Bearer ey");
    assertThat(antwort.headers().allValues("Set-Cookie")).isEmpty();
  }

  @Test
  @DisplayName("REQ-032: Weiterleitungen der API werden nicht verfolgt")
  void keineWeiterleitung() throws Exception {
    var session = meldeAn();
    apiStatus = 302;

    var antwort = api(session);

    assertThat(antwort.statusCode()).isEqualTo(302);
    assertThat(BEI_DER_API).hasSize(1);
  }

  @Test
  @DisplayName("REQ-033: Erst Session (401), dann Header (403), dann Ziel (404); nichts erreicht die API")
  void reihenfolge() throws Exception {
    assertThat(hole("/api/bestellungen").statusCode()).isEqualTo(401);
    assertThat(hole("/api/bestellungen", "X-CSRF", "1").statusCode()).isEqualTo(401);
    assertThat(hole("/api/gibtesnicht").statusCode()).isEqualTo(401);

    var session = meldeAn();
    assertThat(hole("/api/gibtesnicht", "Cookie", session).statusCode()).isEqualTo(403);
    assertThat(hole("/api/bestellungen", "Cookie", session).statusCode()).isEqualTo(403);
    assertThat(hole("/api/bestellungen", "Cookie", session, "X-CSRF", "0").statusCode()).isEqualTo(403);

    for (var pfad : new String[] {"/api/gibtesnicht", "/api/bestellungen/", "/api/bestellungen/1", "/api", "/bff/gibtesnicht"}) {
      var antwort = hole(pfad, "Cookie", session, "X-CSRF", "1");
      assertThat(antwort.statusCode()).as(pfad).isEqualTo(404);
    }
    var post = anfrage("/api/bestellungen", "Cookie", session, "X-CSRF", "1").POST(HttpRequest.BodyPublishers.noBody());
    assertThat(sende(post.build()).statusCode()).isEqualTo(404);
    assertThat(BEI_DER_API).isEmpty();
  }

  @Test
  @DisplayName("REQ-034: Ein Preflight einer fremden Origin erhält keine CORS-Freigabe")
  void keinCors() throws Exception {
    var antwort = sende(anfrage("/api/bestellungen", "Origin", "https://boese.example.com",
        "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-csrf")
        .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build());

    assertThat(antwort.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
  }

  @Test
  @DisplayName("NFR-016: Login, Fehlschlag und API-Aufruf schreiben keine Codes, Tokens, Cookies oder Secrets ins Log")
  void logs(CapturedOutput ausgabe) throws Exception {
    var login = beginne();
    var callback = hole(login.callback(), "Cookie", login.cookie());
    var session = paar(setzt(callback, "__Host-session"));
    api(session);
    hole("/api/bestellungen", "Cookie", session);
    var fehlschlag = beginne();
    hole("/bff/callback?code=geheimer-code&state=" + fehlschlag.state(), "Cookie", fehlschlag.cookie());

    assertThat(ausgabe.getAll()).contains("Login fehlgeschlagen")
        .doesNotContain(login.code(), "geheimer-code", login.state(), wert(login.cookie()), wert(session),
            TestIdentityServer.CLIENT_SECRET, IDP.verifier.getLast())
        .doesNotContain(IDP.ausgegebeneTokens.toArray(String[]::new));
  }

  record Login(String cookie, String state, String code) {
    String callback() {
      return "/bff/callback?code=" + code + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }
  }

  private Login beginne() throws Exception {
    var antwort = hole("/bff/login");
    var p = TestIdentityServer.parameter(URI.create(antwort.headers().firstValue("Location").orElseThrow()).getRawQuery());
    return new Login(paar(setzt(antwort, "__Host-login")), p.get("state"), IDP.code(p));
  }

  /** Vollständiger Login; liefert das Cookie-Paar der Session. */
  private String meldeAn() throws Exception {
    var login = beginne();
    var antwort = hole(login.callback(), "Cookie", login.cookie());
    assertThat(antwort.statusCode()).isEqualTo(303);
    return paar(setzt(antwort, "__Host-session"));
  }

  private HttpResponse<String> api(String session) throws Exception {
    return hole("/api/bestellungen", "X-CSRF", "1", "Cookie", session);
  }

  private static void ohneSession(HttpResponse<String> antwort) {
    assertThat(antwort.statusCode()).isEqualTo(400);
    assertThat(antwort.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
    assertThat(antwort.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
  }

  private static String setzt(HttpResponse<String> antwort, String name) {
    var treffer = new ArrayList<>(antwort.headers().allValues("Set-Cookie"));
    treffer.removeIf(c -> !c.startsWith(name + "="));
    assertThat(treffer).as("Set-Cookie " + name).hasSize(1);
    return treffer.getFirst();
  }

  private static String paar(String setCookie) {
    return setCookie.split(";", 2)[0];
  }

  private static String wert(String cookie) {
    return paar(cookie).split("=", 2)[1];
  }

  private HttpRequest.Builder anfrage(String pfad, String... kopf) {
    var anfrage = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + pfad));
    for (var i = 0; i < kopf.length; i += 2) {
      anfrage.header(kopf[i], kopf[i + 1]);
    }
    return anfrage;
  }

  private HttpResponse<String> hole(String pfad, String... kopf) throws Exception {
    return sende(anfrage(pfad, kopf).build());
  }

  private HttpResponse<String> sende(HttpRequest anfrage) throws Exception {
    return http.send(anfrage, HttpResponse.BodyHandlers.ofString());
  }

  private static HttpServer api() {
    try {
      var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", x -> {
        BEI_DER_API.add(x.getRequestHeaders());
        x.getResponseHeaders().set("Set-Cookie", "von-der-api=1");
        if (apiStatus == 302) {
          x.getResponseHeaders().set("Location", "/woanders");
        }
        TestIdentityServer.antworte(x, apiStatus, x.getRequestURI().getPath().equals("/api/bestellungen")
            ? "[{\"nummer\":\"T-1\"}]" : "{}");
      });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
