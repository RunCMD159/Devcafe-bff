package de.devcafe.tokenhandlerexample;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.testserver.Disruption;
import de.devcafe.tokenhandler.testserver.Endpoint;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.web.SecurityFilterChain;

/** Login, callback and session cookie in the foreign application (REQ-025 to REQ-028). */
class LoginChecksTest extends ExampleApplicationTest {

  @Autowired
  ApplicationContext context;

  @Test
  @DisplayName("REQ-046: The only filter chains of the application are those of the library")
  void noOwnSecurity() {
    assertThat(context.getBeanNamesForType(SecurityFilterChain.class))
        .containsExactlyInAnyOrder("tokenHandlerFilterChain", "tokenHandlerRemainingChain");
  }

  // --- REQ-025 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-025: /bff/login redirects to the identity server with authorization code, state and PKCE S256")
  void redirectsToIdentityServer() throws Exception {
    var response = send("GET", "/bff/login", Map.of());

    assertThat(response.statusCode()).isEqualTo(302);
    var target = URI.create(response.headers().firstValue("Location").orElseThrow());
    assertThat(target.toString().startsWith(IDP.authorizationAddress() + "?")).isTrue();
    var parameters = parameters(target);
    assertThat(parameters.get("response_type")).isEqualTo("code");
    assertThat(parameters.get("code_challenge_method")).isEqualTo("S256");
    assertThat(parameters.keySet()).contains("state", "code_challenge");
  }

  @Test
  @DisplayName("REQ-025: The redirect sets __Host-login and contains no PKCE verifier")
  void noVerifierInTheBrowser() throws Exception {
    var response = send("GET", "/bff/login", Map.of());

    assertThat(setCookies(response, "__Host-login").size()).isEqualTo(1);
    var parameters = parameters(URI.create(response.headers().firstValue("Location").orElseThrow()));
    assertThat(parameters.containsKey("code_verifier")).isFalse();
    assertThat(response.body().isEmpty()).isTrue();
    // Nothing the browser receives is the verifier: no value hashes to the challenge.
    var received = new ArrayList<>(parameters.values());
    received.add(value(response, "__Host-login"));
    var challenge = parameters.get("code_challenge");
    assertThat(received.stream().noneMatch(v -> s256(v).equals(challenge))).isTrue();
  }

  private static String s256(String value) {
    try {
      var hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
      return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  // --- REQ-026 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-026: A successful login answers 303 to the start page, sets the session and deletes __Host-login")
  void completesLogin() throws Exception {
    var start = begin();

    var response = callback(IDP.logIn(start.target()), Map.of("__Host-login", start.loginCookie()));

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(response.headers().firstValue("Location")).hasValue("/");
    cookieDeleted(response, "__Host-login");
    assertThat(call("GET", "/bff/user", value(response, "__Host-session")).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName("REQ-026: A value of __Host-session set before the login is invalid afterwards")
  void earlierSessionIsInvalid() throws Exception {
    var earlier = logIn();
    var planted = UUID.randomUUID().toString();

    for (var before : new String[] {earlier, planted}) {
      var start = begin();
      var response = callback(IDP.logIn(start.target()),
          Map.of("__Host-login", start.loginCookie(), "__Host-session", before));

      assertThat(value(response, "__Host-session").equals(before)).isFalse();
      assertThat(call("GET", "/bff/user", before).statusCode()).isEqualTo(401);
    }
  }

  // --- REQ-027 ------------------------------------------------------------------------------------------------------

  private static void aborted(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(setCookies(response, "__Host-session").isEmpty()).isTrue();
  }

  private static URI withParameter(URI address, String name, String value) {
    return URI.create(address.toString().replaceFirst("([?&]" + name + "=)[^&]*", "$1" + value));
  }

  @Test
  @DisplayName("REQ-027: A missing, wrong or already used state yields 400 without a session")
  void invalidState() throws Exception {
    var start = begin();
    var target = IDP.logIn(start.target());
    var cookies = Map.of("__Host-login", start.loginCookie());

    aborted(callback(URI.create(REDIRECT_URI + "?code=" + parameters(target).get("code")), cookies));
    aborted(callback(withParameter(target, "state", "wrong"), cookies));
    assertThat(IDP.codeRedemptions()).isZero();

    assertThat(callback(target, cookies).statusCode()).isEqualTo(303);
    aborted(callback(target, cookies));
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-027: An error response of the identity server yields 400 without naming code or tokens")
  void errorOfIdentityServer() throws Exception {
    IDP.disrupt(Endpoint.AUTHORIZATION, Disruption.rejection("access_denied"));
    var start = begin();

    var response = callback(IDP.logIn(start.target()), Map.of("__Host-login", start.loginCookie()));

    aborted(response);
    assertThat(containsSecret(response.body() + response.headers().map())).isFalse();
  }

  @Test
  @DisplayName("REQ-027: A rejected code yields 400 without naming code or tokens")
  void rejectedCode() throws Exception {
    var start = begin();
    var wrong = UUID.randomUUID().toString();

    var response = callback(withParameter(IDP.logIn(start.target()), "code", wrong),
        Map.of("__Host-login", start.loginCookie()));

    aborted(response);
    assertThat(IDP.codeRedemptions()).isEqualTo(1);
    var everything = response.body() + response.headers().map();
    assertThat(everything.contains(wrong) || containsSecret(everything)).isFalse();
  }

  // --- REQ-028 ------------------------------------------------------------------------------------------------------

  @Test
  @DisplayName("REQ-028: __Host-session is HttpOnly, Secure, SameSite=Strict with Path=/ and without Domain")
  void protectedCookie() throws Exception {
    var start = begin();

    var response = callback(IDP.logIn(start.target()), Map.of("__Host-login", start.loginCookie()));

    assertThat(attributes(response, "__Host-session"))
        .containsExactlyInAnyOrder("HttpOnly", "Secure", "SameSite=Strict", "Path=/");
  }

  @Test
  @DisplayName("REQ-028: Two logins of the same user yield different cookie values without a token")
  void randomCookieValues() throws Exception {
    var first = logIn();
    var second = logIn();

    assertThat(first.equals(second)).isFalse();
    assertThat(containsSecret(first) || containsSecret(second)).isFalse();
  }
}
