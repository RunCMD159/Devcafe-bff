package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.SessionStore;
import de.devcafe.tokenhandler.store.Sessions;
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

/** Real HTTP against the started test application; sessions are created via the internal service. */
abstract class HttpTest {

  static final String NAME = "Erika Erfunden";

  /** Made-up values, new on every run: logs and responses are searched for them. */
  static final String ACCESS = randomness();
  static final String REFRESH = randomness();
  static final String ID_TOKEN = randomness();

  @LocalServerPort
  int port;

  @Autowired
  Sessions sessions;

  @Autowired
  SessionStore store;

  @Autowired
  TestApplication.SettableClock clock;

  @Autowired
  TestApplication.Targets targets;

  private HttpClient browser;

  @BeforeEach
  void open() {
    browser = HttpClient.newHttpClient();
    targets.arrived.set(0);
  }

  @AfterEach
  void close() {
    browser.close();
  }

  static String randomness() {
    var bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  String logIn() {
    var registration = ClientRegistration.withRegistrationId("test").clientId("customer")
        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
        .tokenUri("https://login.example.com/token").build();
    var now = Instant.parse("2026-12-30T08:00:00Z");
    var client = new OAuth2AuthorizedClient(registration, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, ACCESS, now, now.plusSeconds(60),
            Set.of("openid")),
        new OAuth2RefreshToken(REFRESH, now));
    return sessions.create(client, ID_TOKEN, NAME);
  }

  /**
   * @param id value of the session cookie, or {@code null} for none
   * @param headerValue further headers as pairs of name and value
   */
  HttpResponse<String> send(String methode, String path, String id, String... headerValue)
      throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
        .method(methode, HttpRequest.BodyPublishers.noBody());
    if (id != null) {
      request.header("Cookie", "__Host-session=" + id);
    }
    if (headerValue.length > 0) {
      request.headers(headerValue);
    }
    var response = browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    // The library never uses an HttpSession (ADR 0002).
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("JSESSIONID"));
    return response;
  }

  /** Like the client: with the mandatory header. */
  HttpResponse<String> withHeader(String methode, String path, String id) throws IOException, InterruptedException {
    return send(methode, path, id, "X-CSRF", "1");
  }
}
