package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Login through the library as the BFF configures it; carries over the checks of the walking skeleton. */
class LoginTest extends BffHttpTest {

  @Test
  @DisplayName("REQ-025: /bff/login redirects to the identity server with code, state, nonce and PKCE S256")
  void loginStart() throws Exception {
    var response = fetch("/bff/login");

    assertThat(response.statusCode()).isEqualTo(302);
    var target = response.headers().firstValue("Location").orElseThrow();
    assertThat(target).startsWith(IDP.authorizationAddress() + "?");
    var p = parameters(target.substring(target.indexOf('?') + 1));
    assertThat(p).containsEntry("response_type", "code").containsEntry("client_id", "bestell-bff")
        .containsEntry("redirect_uri", "https://app.example.com/bff/callback")
        .containsEntry("code_challenge_method", "S256").doesNotContainKey("code_verifier");
    assertThat(p.get("state")).isNotBlank();
    assertThat(p.get("nonce")).isNotBlank();
    assertThat(p.get("code_challenge")).hasSize(43);
    // "basic" delivers the subject in the access token of Keycloak.
    assertThat(p.get("scope").split(" ")).containsExactlyInAnyOrder("openid", "profile", "basic");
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
    assertThat(value(cookies.getFirst()).matches("[A-Za-z0-9_-]{43}")).isTrue();
  }

  @Test
  @DisplayName("REQ-026: The callback creates a session, redirects with 303 and deletes __Host-login")
  void callback() throws Exception {
    var login = begin();

    var response = fetch(login.callback(), "Cookie", login.cookie());

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(response.headers().firstValue("Location")).hasValue("/");
    assertThat(sets(response, "__Host-session"))
        .contains("; Path=/", "; Secure", "; HttpOnly", "; SameSite=Strict").doesNotContain("Domain");
    assertThat(sets(response, "__Host-login")).startsWith("__Host-login=;").contains("Max-Age=0");
    assertThat(response.headers().allValues("Set-Cookie")).hasSize(2);
  }

  @Test
  @DisplayName("REQ-026: A value of __Host-session set before the login is not valid afterwards")
  void oldSession() throws Exception {
    var old = signIn();
    var login = begin();

    var response = fetch(login.callback(), "Cookie", login.cookie() + "; " + old);

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(pair(sets(response, "__Host-session")).equals(old)).isFalse();
    assertThat(orders(old).statusCode()).isEqualTo(401);
    assertThat(API.arrived).isEmpty();
  }

  @Test
  @DisplayName("REQ-027: A wrong, missing or used state yields 400 without a session")
  void wrongState() throws Exception {
    var login = begin();

    withoutSession(fetch("/bff/callback?code=x&state=wrong", "Cookie", login.cookie()));
    withoutSession(fetch("/bff/callback?code=x", "Cookie", login.cookie()));
    withoutSession(fetch(login.callback()));
    assertThat(fetch(login.callback(), "Cookie", login.cookie()).statusCode()).isEqualTo(303);
    withoutSession(fetch(login.callback(), "Cookie", login.cookie()));
  }

  @Test
  @DisplayName("REQ-027: An error response or a rejected code yields 400 without code and tokens in the response")
  void rejected() throws Exception {
    var login = begin();
    var state = parameters(login.redirectBack().getRawQuery()).get("state");
    withoutSession(fetch("/bff/callback?error=access_denied&state=" + state, "Cookie", login.cookie()));

    var second = begin();
    var secondState = parameters(second.redirectBack().getRawQuery()).get("state");
    var response = fetch("/bff/callback?code=unknown-code&state=" + secondState, "Cookie", second.cookie());
    withoutSession(response);
    assertThat(response.body()).doesNotContain("unknown-code", "invalid_grant");
  }

  @Test
  @DisplayName("REQ-027: A pending login lapses after 10 minutes")
  void lapses() throws Exception {
    var login = begin();
    clock.ahead(Duration.ofMinutes(10));

    withoutSession(fetch(login.callback(), "Cookie", login.cookie()));
  }

  @Test
  @DisplayName("REQ-027: A pending login is still valid shortly before expiry")
  void stillValid() throws Exception {
    var login = begin();
    clock.ahead(Duration.ofMinutes(10).minusSeconds(5));

    assertThat(fetch(login.callback(), "Cookie", login.cookie()).statusCode()).isEqualTo(303);
  }

  private static void withoutSession(java.net.http.HttpResponse<String> response) {
    assertProblem(response, 400);
    assertThat(response.headers().allValues("Set-Cookie")).noneMatch(c -> c.startsWith("__Host-session"));
  }

  private static Map<String, String> parameters(String query) {
    return Arrays.stream(query.split("&")).map(pair -> pair.split("=", 2)).collect(Collectors.toMap(
        parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
        parts -> parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : ""));
  }
}
