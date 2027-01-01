package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

/** The whole BFF over real HTTP, with the test identity server of the library and a stub order API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(BffHttpTest.TestBeans.class)
abstract class BffHttpTest {

  static final TestIdentityServer IDP = TestIdentityServer.start();
  static final StubOrderApi API = new StubOrderApi();

  static final class SettableClock extends Clock {
    private volatile Duration offset = Duration.ZERO;

    void ahead(Duration duration) {
      offset = offset.plus(duration);
    }

    void reset() {
      offset = Duration.ZERO;
    }

    @Override
    public Instant instant() {
      return Instant.now().plus(offset);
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

  @TestConfiguration(proxyBeanMethods = false)
  static class TestBeans {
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
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-secret", IDP::clientSecretValue);
    registry.add("bff.order-api", API::address);
  }

  @LocalServerPort int port;
  @Autowired SettableClock clock;

  private HttpClient browser;

  @BeforeEach
  void fresh() {
    IDP.reset();
    API.reset();
    clock.reset();
    browser = HttpClient.newHttpClient();
  }

  @AfterEach
  void close() {
    API.reset();
    browser.close();
  }

  /** A started login: cookie pair {@code __Host-login} and the redirect back of the identity server. */
  record Login(String cookie, URI authorizationRequest, URI redirectBack) {
    String callback() {
      return "/bff/callback?" + redirectBack.getRawQuery();
    }
  }

  Login begin() throws Exception {
    var response = fetch("/bff/login");
    assertThat(response.statusCode()).isEqualTo(302);
    var target = URI.create(response.headers().firstValue("Location").orElseThrow());
    return new Login(pair(sets(response, "__Host-login")), target, IDP.logIn(target));
  }

  /** Complete login; returns the cookie pair of the session. */
  String signIn() throws Exception {
    var login = begin();
    var response = fetch(login.callback(), "Cookie", login.cookie());
    assertThat(response.statusCode()).isEqualTo(303);
    return pair(sets(response, "__Host-session"));
  }

  HttpResponse<String> orders(String session) throws Exception {
    return fetch("/api/bestellungen", "X-CSRF", "1", "Cookie", session);
  }

  HttpRequest.Builder request(String path, String... headers) {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .timeout(Duration.ofSeconds(15));
    for (var i = 0; i < headers.length; i += 2) {
      request.header(headers[i], headers[i + 1]);
    }
    return request;
  }

  HttpResponse<String> fetch(String path, String... headers) throws Exception {
    return send(request(path, headers).build());
  }

  HttpResponse<String> send(String method, String path, String... headers) throws Exception {
    return send(request(path, headers).method(method, HttpRequest.BodyPublishers.noBody()).build());
  }

  private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    return browser.send(request, HttpResponse.BodyHandlers.ofString());
  }

  static String sets(HttpResponse<?> response, String name) {
    var hits = response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "=")).toList();
    assertThat(hits).as("number of Set-Cookie " + name).hasSize(1);
    return hits.getFirst();
  }

  static String pair(String setCookie) {
    return setCookie.split(";", 2)[0];
  }

  static String value(String cookie) {
    return pair(cookie).split("=", 2)[1];
  }

  static void assertProblem(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(t -> assertThat(t).startsWith("application/problem+json"));
    assertThat(response.body()).contains("\"status\":" + status);
  }
}
