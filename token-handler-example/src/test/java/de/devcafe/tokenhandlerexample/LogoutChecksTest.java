package de.devcafe.tokenhandlerexample;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** Logout in the foreign application (REQ-042, REQ-043). */
@ExtendWith(OutputCaptureExtension.class)
class LogoutChecksTest extends ExampleApplicationTest {

  private static URI logoutUrl(HttpResponse<String> response) {
    var body = JsonMapper.shared().readValue(response.body(), Map.class);
    return URI.create((String) body.get("logoutUrl"));
  }

  /** Presents a refresh token to the identity server like somebody who has copied it. */
  private static int refreshStatus(String refreshToken) throws Exception {
    var basic = Base64.getEncoder()
        .encodeToString((IDP.clientId() + ":" + IDP.clientSecretValue()).getBytes(StandardCharsets.UTF_8));
    var request = HttpRequest.newBuilder(IDP.tokenAddress())
        .header("Authorization", "Basic " + basic)
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token&refresh_token=" + refreshToken))
        .build();
    try (var client = IDP.trust().newClient()) {
      return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
  }

  @Test
  @DisplayName("REQ-042: Logout deletes __Host-session and the old cookie value gets 401")
  void endsSession() throws Exception {
    var session = logIn();

    var response = logout(session);

    assertThat(response.statusCode()).isEqualTo(200);
    cookieDeleted(response, "__Host-session");
    assertThat(call("GET", "/bff/user", session).statusCode()).isEqualTo(401);
    assertThat(orders(session).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName("REQ-042: The identity server rejects the refresh token after the logout")
  void revokesRefreshToken() throws Exception {
    var session = logIn();
    var refreshToken = store.read(session).orElseThrow().client().getRefreshToken().getTokenValue();

    assertThat(logout(session).statusCode()).isEqualTo(200);

    assertThat(refreshStatus(refreshToken)).isEqualTo(400);
  }

  @Test
  @DisplayName("REQ-042: The logout address leads to the identity server and names the application as return address")
  void logoutAddress() throws Exception {
    var address = logoutUrl(logout(logIn()));

    assertThat(address.toString().startsWith(IDP.logoutAddress() + "?")).isTrue();
    var parameters = parameters(address);
    assertThat(parameters.get("post_logout_redirect_uri")).isEqualTo(START_PAGE);
    assertThat(parameters.containsKey("id_token_hint")).isTrue();
  }

  @Test
  @DisplayName("REQ-043: With a stopped identity server the session ends within 6 seconds with a warning without tokens")
  void endsSessionWithoutIdentityServer(CapturedOutput log) throws Exception {
    var session = logIn();
    IDP.stop();
    var before = log.getAll().length();
    var start = System.nanoTime();

    var response = logout(session);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(LIMIT);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(store.read(session).isEmpty()).isTrue();
    var entries = log.getAll().substring(before);
    assertThat(entries.lines().filter(l -> l.contains(" WARN ")).anyMatch(l -> l.contains("Revoking"))).isTrue();
    assertThat(entries.contains(session) || containsSecret(entries)).isFalse();
  }
}
