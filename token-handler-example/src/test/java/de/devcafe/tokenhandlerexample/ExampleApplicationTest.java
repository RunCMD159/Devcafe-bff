package de.devcafe.tokenhandlerexample;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The example application as it is, over real HTTP, against the test identity server of the library. A test only adds
 * what it needs to reach that server and to move time. Assertions never print cookie values, codes or tokens.
 */
@SpringBootTest(classes = TokenHandlerExampleApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ExampleApplicationTest.TestEnvironment.class)
abstract class ExampleApplicationTest {

  static final String REDIRECT_URI = "https://app.example.com/bff/callback";
  static final String START_PAGE = "https://app.example.com/";
  static final Duration LIMIT = Duration.ofSeconds(6);

  // Lives until the end of the JVM: the cached contexts need it for that long.
  static final TestIdentityServer IDP = TestIdentityServer.start();

  static final class SettableClock extends Clock {
    private volatile Instant now = Instant.parse("2026-12-30T08:00:00Z");

    void ahead(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public Instant instant() {
      return now;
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

  /** The two replacements the library offers for tests. */
  @TestConfiguration(proxyBeanMethods = false)
  static class TestEnvironment {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.trust().sslContext();
    }

    @Bean
    SettableClock tokenHandlerClock() {
      return new SettableClock();
    }
  }

  @DynamicPropertySource
  static void identityServer(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientSecretValue);
  }

  /** A started login: value of the login cookie and address at the identity server. */
  record Start(String loginCookie, URI target) {}

  @LocalServerPort
  int port;

  @Autowired
  SettableClock clock;

  @Autowired
  SessionStore store;

  private HttpClient browser;

  @BeforeEach
  void openBrowser() {
    IDP.reset();
    // Follows no redirect: every step of the browser is visible in the test.
    browser = HttpClient.newHttpClient();
  }

  @AfterEach
  void closeBrowser() {
    IDP.reset();
    browser.close();
  }

  HttpResponse<String> send(String method, String path, Map<String, String> cookies, String... headers)
      throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .method(method, HttpRequest.BodyPublishers.noBody());
    if (!cookies.isEmpty()) {
      request.header("Cookie", String.join("; ",
          cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).toList()));
    }
    if (headers.length > 0) {
      request.headers(headers);
    }
    return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** A call of the client code: session cookie and mandatory header. */
  HttpResponse<String> call(String method, String path, String session) throws IOException, InterruptedException {
    return send(method, path, Map.of("__Host-session", session), "X-CSRF", "1");
  }

  HttpResponse<String> orders(String session) throws IOException, InterruptedException {
    return call("GET", "/api/orders", session);
  }

  HttpResponse<String> logout(String session) throws IOException, InterruptedException {
    return call("POST", "/bff/logout", session);
  }

  Start begin() throws IOException, InterruptedException {
    var response = send("GET", "/bff/login", Map.of());
    assertThat(response.statusCode()).isEqualTo(302);
    return new Start(value(response, "__Host-login"),
        URI.create(response.headers().firstValue("Location").orElseThrow()));
  }

  /** The browser follows the redirect back of the identity server. */
  HttpResponse<String> callback(URI target, Map<String, String> cookies) throws IOException, InterruptedException {
    var query = target.getRawQuery() == null ? "" : "?" + target.getRawQuery();
    return send("GET", target.getRawPath() + query, cookies);
  }

  /** @return value of the session cookie after a complete login */
  String logIn() throws IOException, InterruptedException {
    var start = begin();
    var response = callback(IDP.logIn(start.target()), Map.of("__Host-login", start.loginCookie()));
    assertThat(response.statusCode()).isEqualTo(303);
    return value(response, "__Host-session");
  }

  static List<String> setCookies(HttpResponse<?> response, String name) {
    return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "=")).toList();
  }

  static String value(HttpResponse<?> response, String name) {
    var cookie = setCookies(response, name).stream().findFirst()
        .orElseThrow(() -> new AssertionError("Cookie missing: " + name));
    return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
  }

  /** The attributes of the one cookie of this name, without its value, so that they can be printed. */
  static List<String> attributes(HttpResponse<?> response, String name) {
    var cookies = setCookies(response, name);
    assertThat(cookies.size()).as(name).isEqualTo(1);
    var parts = new ArrayList<>(List.of(cookies.get(0).split("; ")));
    parts.remove(0);
    return parts;
  }

  static void cookieDeleted(HttpResponse<?> response, String name) {
    assertThat(attributes(response, name)).contains("Max-Age=0", "Secure", "Path=/");
    assertThat(value(response, name).isEmpty()).isTrue();
  }

  static Map<String, String> parameters(URI address) {
    var values = new LinkedHashMap<String, String>();
    for (var pair : address.getRawQuery().split("&")) {
      var parts = pair.split("=", 2);
      values.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return values;
  }

  static boolean containsSecret(String text) {
    return IDP.secretValues().stream().anyMatch(text::contains);
  }
}
