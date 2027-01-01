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

/** Login and API call over real HTTP against a test identity server and a test API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class WalkingSkeletonTest {

  static final TestIdentityServer IDP = new TestIdentityServer();
  static final List<Headers> AT_THE_API = new CopyOnWriteArrayList<>();
  static volatile int apiStatus = 200;
  static final HttpServer API = api();

  @LocalServerPort int port;

  private final HttpClient http = HttpClient.newHttpClient();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    var secretText = Files.createTempFile("client-secret", "");
    secretText.toFile().deleteOnExit();
    Files.writeString(secretText, TestIdentityServer.CLIENT_SECRET);
    registry.add("bff.issuer", IDP::issuer);
    registry.add("bff.client-secret-file", secretText::toString);
    registry.add("bff.order-api", () -> "http://127.0.0.1:" + API.getAddress().getPort());
  }

  @AfterAll
  static void stop() {
    IDP.stop();
    API.stop(0);
  }

  @BeforeEach
  void emptyOne() {
    AT_THE_API.clear();
    apiStatus = 200;
  }

  @Test
  @DisplayName("REQ-025: /bff/login redirects to the identity server with code, state, nonce and PKCE S256")
  void loginStart() throws Exception {
    var response = fetch("/bff/login");

    assertThat(response.statusCode()).isEqualTo(302);
    var target = response.headers().firstValue("Location").orElseThrow();
    assertThat(target).startsWith(IDP.issuer() + "/protocol/openid-connect/auth?");
    var p = TestIdentityServer.parameter(URI.create(target).getRawQuery());
    assertThat(p).containsEntry("response_type", "code").containsEntry("client_id", "bestell-bff")
        .containsEntry("redirect_uri", "https://app.example.com/bff/callback").containsEntry("code_challenge_method", "S256");
    assertThat(p.get("state")).isNotBlank();
    assertThat(p.get("nonce")).isNotBlank();
    assertThat(p.get("code_challenge")).hasSize(43);
    assertThat(p.get("scope").split(" ")).containsExactlyInAnyOrder("openid", "profile", "basic");
    assertThat(p).doesNotContainKey("code_verifier");
  }

  @Test
  @DisplayName("REQ-025: The response sets only __Host-login with protected attributes and without content of the login")
  void loginCookie() throws Exception {
    var response = fetch("/bff/login");

    var cookies = response.headers().allValues("Set-Cookie");
    assertThat(cookies).hasSize(1);
    assertThat(cookies.getFirst()).startsWith("__Host-login=")
        .contains("; Path=/", "; Secure", "; HttpOnly", "; SameSite=Strict", "; Max-Age=600")
        .doesNotContain("Domain");
    // 256 bits of randomness, nothing else: neither verifier nor state.
    assertThat(value(cookies.getFirst())).matches("[A-Za-z0-9_-]{43}");
    var p = TestIdentityServer.parameter(URI.create(response.headers().firstValue("Location").orElseThrow()).getRawQuery());
    assertThat(cookies.getFirst()).doesNotContain(p.get("state"));
  }

  @Test
  @DisplayName("REQ-026: The callback creates a session, redirects with 303 and deletes __Host-login")
  void callback() throws Exception {
    var login = begin();

    var response = fetch(login.callback(), "Cookie", login.cookie());

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(response.headers().firstValue("Location")).hasValue("/");
    var session = sets(response, "__Host-session");
    assertThat(session).contains("; Path=/", "; Secure", "; HttpOnly", "; SameSite=Strict").doesNotContain("Domain");
    assertThat(sets(response, "__Host-login")).startsWith("__Host-login=;").contains("Max-Age=0");
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("JSESSIONID"));
    // The verifier only went to the identity server, never to the browser.
    assertThat(IDP.verifier).isNotEmpty();
    assertThat(response.headers().map().toString()).doesNotContain(IDP.verifier.getLast());
  }

  @Test
  @DisplayName("REQ-026: A value of __Host-session set before the login is not valid afterwards")
  void oldSession() throws Exception {
    var old = signIn();
    var login = begin();

    var response = fetch(login.callback(), "Cookie", login.cookie() + "; " + old);

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(pair(sets(response, "__Host-session"))).isNotEqualTo(old);
    assertThat(api(old).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-027: A wrong, missing or used state yields 400 without a session")
  void wrongState() throws Exception {
    var login = begin();
    var wrong = "/bff/callback?code=x&state=wrong";

    withoutSession(fetch(wrong, "Cookie", login.cookie()));
    withoutSession(fetch("/bff/callback?code=x", "Cookie", login.cookie()));
    withoutSession(fetch(login.callback()));
    assertThat(fetch(login.callback(), "Cookie", login.cookie()).statusCode()).isEqualTo(303);
    withoutSession(fetch(login.callback(), "Cookie", login.cookie()));
  }

  @Test
  @DisplayName("REQ-027: An error response or a rejected code yields 400 without code and tokens in the response")
  void rejected() throws Exception {
    var login = begin();
    var error = fetch("/bff/callback?error=access_denied&state=" + login.state(), "Cookie", login.cookie());
    withoutSession(error);

    var secondOne = begin();
    var response = fetch("/bff/callback?code=unknown-code&state=" + secondOne.state(), "Cookie", secondOne.cookie());
    withoutSession(response);
    assertThat(response.body()).doesNotContain("unknown-code", "invalid_grant");
  }

  @Test
  @DisplayName("REQ-032: GET /api/bestellungen arrives at the API with the access token of the session")
  void forwarding() throws Exception {
    var session = signIn();

    var response = api(session);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("[{\"nummer\":\"T-1\"}]");
    assertThat(AT_THE_API).hasSize(1);
    assertThat(AT_THE_API.getFirst().get("Authorization"))
        .containsExactly("Bearer " + IDP.issuedTokens.get(IDP.issuedTokens.size() - 3));
  }

  @Test
  @DisplayName("REQ-032: Cookies and an own Authorization header do not reach the API")
  void withoutForeign() throws Exception {
    var session = signIn();

    var response = fetch("/api/bestellungen", "X-CSRF", "1", "Cookie", session + "; other=value",
        "Authorization", "Bearer injected", "authorization", "Basic ZWluZ2VzY2hsZXVzdA==");

    assertThat(response.statusCode()).isEqualTo(200);
    var atApi = AT_THE_API.getFirst();
    assertThat(atApi.containsKey("Cookie")).isFalse();
    assertThat(atApi.get("Authorization")).hasSize(1);
    assertThat(atApi.getFirst("Authorization")).startsWith("Bearer ey");
    assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
  }

  @Test
  @DisplayName("REQ-032: Redirects of the API are not followed")
  void noRedirect() throws Exception {
    var session = signIn();
    apiStatus = 302;

    var response = api(session);

    assertThat(response.statusCode()).isEqualTo(302);
    assertThat(AT_THE_API).hasSize(1);
  }

  @Test
  @DisplayName("REQ-033: First session (401), then header (403), then target (404); nothing reaches the API")
  void order() throws Exception {
    assertThat(fetch("/api/bestellungen").statusCode()).isEqualTo(401);
    assertThat(fetch("/api/bestellungen", "X-CSRF", "1").statusCode()).isEqualTo(401);
    assertThat(fetch("/api/gibtesnicht").statusCode()).isEqualTo(401);

    var session = signIn();
    assertThat(fetch("/api/gibtesnicht", "Cookie", session).statusCode()).isEqualTo(403);
    assertThat(fetch("/api/bestellungen", "Cookie", session).statusCode()).isEqualTo(403);
    assertThat(fetch("/api/bestellungen", "Cookie", session, "X-CSRF", "0").statusCode()).isEqualTo(403);

    for (var path : new String[] {"/api/gibtesnicht", "/api/bestellungen/", "/api/bestellungen/1", "/api", "/bff/gibtesnicht"}) {
      var response = fetch(path, "Cookie", session, "X-CSRF", "1");
      assertThat(response.statusCode()).as(path).isEqualTo(404);
    }
    var post = request("/api/bestellungen", "Cookie", session, "X-CSRF", "1").POST(HttpRequest.BodyPublishers.noBody());
    assertThat(send(post.build()).statusCode()).isEqualTo(404);
    assertThat(AT_THE_API).isEmpty();
  }

  @Test
  @DisplayName("REQ-034: A preflight of a foreign origin gets no CORS permission")
  void noCors() throws Exception {
    var response = send(request("/api/bestellungen", "Origin", "https://boese.example.com",
        "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-csrf")
        .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build());

    assertThat(response.headers().map().keySet()).noneMatch(n -> n.toLowerCase().startsWith("access-control-"));
  }

  @Test
  @DisplayName("NFR-016: Login, failure and API call write no codes, tokens, cookies or secrets into the log")
  void logs(CapturedOutput output) throws Exception {
    var login = begin();
    var callback = fetch(login.callback(), "Cookie", login.cookie());
    var session = pair(sets(callback, "__Host-session"));
    api(session);
    fetch("/api/bestellungen", "Cookie", session);
    var failure = begin();
    fetch("/bff/callback?code=secret-code&state=" + failure.state(), "Cookie", failure.cookie());

    assertThat(output.getAll()).contains("Login failed")
        .doesNotContain(login.code(), "secret-code", login.state(), value(login.cookie()), value(session),
            TestIdentityServer.CLIENT_SECRET, IDP.verifier.getLast())
        .doesNotContain(IDP.issuedTokens.toArray(String[]::new));
  }

  record Login(String cookie, String state, String code) {
    String callback() {
      return "/bff/callback?code=" + code + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }
  }

  private Login begin() throws Exception {
    var response = fetch("/bff/login");
    var p = TestIdentityServer.parameter(URI.create(response.headers().firstValue("Location").orElseThrow()).getRawQuery());
    return new Login(pair(sets(response, "__Host-login")), p.get("state"), IDP.code(p));
  }

  /** Complete login; returns the cookie pair of the session. */
  private String signIn() throws Exception {
    var login = begin();
    var response = fetch(login.callback(), "Cookie", login.cookie());
    assertThat(response.statusCode()).isEqualTo(303);
    return pair(sets(response, "__Host-session"));
  }

  private HttpResponse<String> api(String session) throws Exception {
    return fetch("/api/bestellungen", "X-CSRF", "1", "Cookie", session);
  }

  private static void withoutSession(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
    assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
  }

  private static String sets(HttpResponse<String> response, String name) {
    var hit = new ArrayList<>(response.headers().allValues("Set-Cookie"));
    hit.removeIf(c -> !c.startsWith(name + "="));
    assertThat(hit).as("Set-Cookie " + name).hasSize(1);
    return hit.getFirst();
  }

  private static String pair(String setCookie) {
    return setCookie.split(";", 2)[0];
  }

  private static String value(String cookie) {
    return pair(cookie).split("=", 2)[1];
  }

  private HttpRequest.Builder request(String path, String... headerValue) {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    for (var i = 0; i < headerValue.length; i += 2) {
      request.header(headerValue[i], headerValue[i + 1]);
    }
    return request;
  }

  private HttpResponse<String> fetch(String path, String... headerValue) throws Exception {
    return send(request(path, headerValue).build());
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static HttpServer api() {
    try {
      var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", x -> {
        AT_THE_API.add(x.getRequestHeaders());
        x.getResponseHeaders().set("Set-Cookie", "from-the-api=1");
        if (apiStatus == 302) {
          x.getResponseHeaders().set("Location", "/woanders");
        }
        TestIdentityServer.respond(x, apiStatus, x.getRequestURI().getPath().equals("/api/bestellungen")
            ? "[{\"nummer\":\"T-1\"}]" : "{}");
      });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
